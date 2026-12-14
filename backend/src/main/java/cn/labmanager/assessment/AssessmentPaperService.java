package cn.labmanager.assessment;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssessmentPaperService {
  private static final Pattern POSITION_REFERENCE =
      Pattern.compile(
          "以上|上述(?:选项|各项)|前(?:两|三|四)项|以下(?:各项|选项)均|"
              + "(?<![A-ZＡ-Ｚ])[A-HＡ-Ｈ]\\s*(?:项|、|和|与|及|[，,])|(?:选项|答案)\\s*[A-HＡ-Ｈ](?![A-ZＡ-Ｚ])",
          Pattern.CASE_INSENSITIVE);
  private final Database database;
  private final AccessControl access;
  private final AssessmentBankService bank;
  private final AnswerPaper paper;
  private final AssessmentMediaService media;
  private final ObjectMapper mapper;
  private final SecureRandom random = new SecureRandom();

  public AssessmentPaperService(
      Database database,
      AccessControl access,
      AssessmentBankService bank,
      AnswerPaper paper,
      AssessmentMediaService media,
      ObjectMapper mapper) {
    this.database = database;
    this.access = access;
    this.bank = bank;
    this.paper = paper;
    this.media = media;
    this.mapper = mapper;
  }

  public List<Map<String, Object>> drafts() {
    return database.list(
        "SELECT id,title,mode,duration_minutes,answer_release,practice_feedback,"
            + " exam_score_release,exam_review_release,exam_grade_check_required,question_count,maximum_score,revision"
            + " FROM assessment_paper_drafts WHERE "
            + ownerFilter()
            + " ORDER BY id DESC");
  }

  private String ownerFilter() {
    var user = access.user();
    return user.role().equals("admin") ? "1=1" : "owner_id=" + user.id();
  }

  private Map<String, Object> draftRow(long draftId, boolean lock) {
    return database.one(
        "SELECT * FROM assessment_paper_drafts WHERE id=? AND "
            + ownerFilter()
            + (lock ? " FOR UPDATE" : ""),
        draftId);
  }

  public Map<String, Object> draft(long draftId) {
    var row = draftRow(draftId, false);
    row.put("questions", paper.fromSnapshot(row.remove("paper_snapshot")));
    row.put("gradeThresholds", GradeThresholds.fromStorage(database, row.remove("grade_thresholds")));
    return row;
  }

  @Transactional
  public Map<String, Object> saveDraft(Long draftId, Map<String, Object> body) {
    String title = text(body, "title", 120);
    String mode = choice(body, "mode", "practice", "exam");
    int minutes = integer(body, "durationMinutes", 1, 180);
    String release = answerRelease(body, mode);
    String practiceFeedback = PracticeFeedback.forRequest(body, mode).value;
    var examRelease = ExamRelease.fromRequest(body, mode);
    var existing = draftId == null ? null : draftRow(draftId, true);
    var thresholds = body.containsKey("gradeThresholds") || existing == null
        ? GradeThresholds.fromRequest(body)
        : GradeThresholds.fromStorage(database, existing.get("grade_thresholds"));
    if (existing != null
        && integer(body, "revision", 1, Integer.MAX_VALUE)
            != ((Number) existing.get("revision")).intValue()) {
      throw new BusinessException(HttpStatus.CONFLICT, "试卷草稿已更新，请重新加载");
    }
    var questions = prepare(body);
    checkPreview(body, questions);
    String snapshot = database.json(questions);
    int score = maximumScore(questions);
    if (existing == null) {
      draftId =
          database.insert(
              "assessment_paper_drafts",
              fields(
                  "owner_id",
                  access.user().id(),
                  "title",
                  title,
                  "mode",
                  mode,
                  "duration_minutes",
                  minutes,
                  "answer_release",
                  release,
                  "practice_feedback",
                  practiceFeedback,
                  "grade_thresholds",
                  database.json(thresholds),
                  "exam_score_release",
                  examRelease.scorePolicy(),
                  "exam_review_release",
                  examRelease.reviewPolicy(),
                  "exam_grade_check_required",
                  ExamRelease.requiresGradeCheck(body, examRelease),
                  "paper_snapshot",
                  snapshot,
                  "question_count",
                  questions.size(),
                  "maximum_score",
                  score));
    } else {
      database.execute(
          "UPDATE assessment_paper_drafts SET title=?,mode=?,duration_minutes=?,answer_release=?,practice_feedback=?,"
              + "exam_score_release=?,exam_review_release=?,exam_grade_check_required=?,"
              + "paper_snapshot=?,question_count=?,maximum_score=?,grade_thresholds=?,revision=revision+1 WHERE id=?",
          title,
          mode,
          minutes,
          release,
          practiceFeedback,
          examRelease.scorePolicy(),
          examRelease.reviewPolicy(),
          ExamRelease.requiresGradeCheck(body, examRelease),
          snapshot,
          questions.size(),
          score,
          database.json(thresholds),
          draftId);
    }
    access.audit("save_assessment_draft", "assessment_paper_draft", draftId);
    return draft(draftId);
  }

  @Transactional
  public Map<String, Object> preview(Map<String, Object> body) {
    return previewQuestions(prepare(body));
  }

  Map<String, Object> previewQuestions(List<AnswerPaper.Question> questions) {
    var warnings = new ArrayList<String>();
    for (int index = 0; index < questions.size(); index++) {
      var question = questions.get(index);
      if (question.type().equals("single") && dependsOnPosition(question)) {
        warnings.add(
            "原卷第 "
                + (index + 1)
                + " 题可能依赖选项位置"
                + (question.fixedOptionOrder() ? "，已锁定选项顺序。" : "，请检查措辞或锁定选项顺序。"));
      }
    }
    var shuffled =
        paper.shuffled(questions, random).stream()
            .map(
                question -> {
                  var preview = fields(
                        "id",
                        question.id(),
                        "type",
                        question.type(),
                        "prompt",
                        question.prompt(),
                        "options",
                        question.options(),
                        "image",
                        question.image(),
                        "score",
                        question.points());
                  if (question.python() != null) preview.put("python", question.python().visible(false));
                  if (question.diagram() != null) preview.put("diagram", question.diagram());
                  return preview;
                })
            .toList();
    return fields(
        "questions",
        shuffled,
        "warnings",
        warnings,
        "maximumScore",
        maximumScore(questions),
        "signature",
        signature(questions));
  }

  List<AnswerPaper.Question> revise(
      List<AnswerPaper.Question> original, Map<String, Object> body) {
    if (!(body.get("questionOrder") instanceof List<?> sequence)
        || sequence.isEmpty()
        || sequence.size() > 200) throw new BusinessException("请选择 1～200 道题目");
    var keys = sequence.stream().map(key -> Objects.toString(key, "")).toList();
    if (new HashSet<>(keys).size() != keys.size()) throw new BusinessException("请选择不重复的题目");
    var configured =
        body.get("questionSettings") instanceof Map<?, ?> settings ? settings : Map.of();
    var questionsByKey = new HashMap<String, AnswerPaper.Question>();
    for (var question : original)
      questionsByKey.put(question.id(), configure(question, configured.get(question.id())));
    var additions = keys.stream().filter(key -> !questionsByKey.containsKey(key)).toList();
    if (!additions.isEmpty()) {
      if (additions.stream().anyMatch(key -> !key.matches("[1-9][0-9]{0,18}")))
        throw new BusinessException("题目不在原卷或可用题库中");
      var added = prepare(fields("questionIds", additions, "questionSettings", configured));
      for (int index = 0; index < additions.size(); index++)
        questionsByKey.put(additions.get(index), added.get(index));
    }
    var overrides = body.get("questionOverrides") instanceof Map<?, ?> edits ? edits : Map.of();
    var revised = keys.stream()
        .map(key -> overrideContent(questionsByKey.get(key), overrides.get(key)))
        .toList();
    if (revised.stream().map(question -> question.id()
            .replaceFirst("^(q[0-9]+)v[0-9]+(?:e[0-9a-f]{24})?$", "$1"))
            .distinct().count() != revised.size())
      throw new BusinessException("同一道题不能在试卷中重复出现");
    validateImages(revised);
    return revised;
  }

  private AnswerPaper.Question overrideContent(AnswerPaper.Question original, Object value) {
    if (value == null) return original;
    if (original.python() != null) throw new BusinessException("请在题库中编辑 Python 补全题");
    if (original.diagram() != null) throw new BusinessException("请在题库中编辑示意图填空题");
    if (!(value instanceof Map<?, ?> edit)
        || !(edit.get("optionTexts") instanceof List<?> optionTexts)
        || optionTexts.size() != original.options().size())
      throw new BusinessException("请填写题干、选项和答案");
    var options = new ArrayList<AnswerPaper.Option>();
    for (int index = 0; index < original.options().size(); index++) {
      var option = original.options().get(index);
      options.add(new AnswerPaper.Option(option.id(),
          original.type().equals("judgment") ? option.text() : Objects.toString(optionTexts.get(index), ""),
          option.image()));
    }
    var normalized = bank.validatePaperEdit(fields(
        "type", original.type(), "prompt", edit.get("prompt"), "options", options,
        "correct", edit.get("correct"), "explanation", edit.get("explanation"),
        "image", original.image(), "score", original.points()), original.id());
    if (Objects.equals(normalized.prompt(), original.prompt())
        && Objects.equals(normalized.options(), original.options())
        && Objects.equals(normalized.correct(), original.correct())
        && Objects.equals(normalized.explanation(), original.explanation())) return original;
    // Changed content must not be counted together with attempts that saw an older answer.
    String digest = digest(database.json(normalized));
    String revisedId = original.id().matches("q[0-9]+v[0-9]+(?:e[0-9a-f]{24})?")
        ? original.id().replaceFirst("e[0-9a-f]{24}$", "") + "e" + digest.substring(0, 24)
        : "revised-" + digest;
    return new AnswerPaper.Question(revisedId, normalized.type(), normalized.prompt(),
        normalized.options(), normalized.correct(), normalized.explanation(), normalized.image(),
        normalized.score(), original.fixedOptionOrder(), original.chapter(), original.knowledge());
  }

  @Transactional
  public List<AnswerPaper.Question> documentQuestions(Map<String, Object> body) {
    return prepare(body);
  }

  List<AnswerPaper.Question> prepare(Map<String, Object> body) {
    var quota = body.containsKey("smartPaperQuota") ? SmartPaperQuota.read(body.get("smartPaperQuota")) : null;
    Long draftId = optionalId(body.get("draftId"));
    var configured =
        body.get("questionSettings") instanceof Map<?, ?> settings ? settings : Map.of();
    List<AnswerPaper.Question> questions;
    if (draftId != null) {
      if (quota != null) throw new BusinessException("请重新抽题后再应用智能组卷配额");
      var row = draftRow(draftId, true);
      questions =
          paper.fromSnapshot(row.get("paper_snapshot")).stream()
              .map(question -> configure(question, configured.get(question.id())))
              .toList();
    } else {
      if (!(body.get("questionIds") instanceof List<?> ids) || ids.isEmpty() || ids.size() > 200) {
        throw new BusinessException("请选择 1～200 道题目");
      }
      var numericIds = ids.stream().map(value -> id(value)).toList();
      if (new HashSet<>(numericIds).size() != numericIds.size())
        throw new BusinessException("请选择不重复的题目");
      // Lock in id order so overlapping publications cannot lock the same questions in reverse
      // order.
      var rows = new HashMap<Long, Map<String, Object>>();
      numericIds.stream()
          .sorted()
          .forEach(questionId -> rows.put(questionId, bank.availableForPaper(questionId)));
      long subjectCount = rows.values().stream()
          .map(row -> Objects.toString(row.get("course_id"), "unassigned")).distinct().count();
      if (subjectCount > 1) throw new BusinessException("请使用同一科目的题目；旧题需先归类");
      questions =
          numericIds.stream()
              .map(
                  questionId -> {
                    var row = rows.get(questionId);
                    if (configured.get(questionId.toString()) instanceof Map<?, ?> options
                        && options.containsKey("expectedRevision")
                        && !Objects.toString(row.get("revision")).equals(Objects.toString(options.get("expectedRevision"))))
                      throw new BusinessException(HttpStatus.CONFLICT, "题库题目已更新，请重新智能组卷");
                    var question =
                        mapper.convertValue(
                            database.parse(row.get("body").toString()), AnswerPaper.Question.class);
                    var frozen =
                        new AnswerPaper.Question(
                            "q" + row.get("id") + "v" + row.get("revision"),
                            question.type(),
                            question.prompt(),
                            question.options(),
                            question.correct(),
                            question.explanation(),
                            question.image(),
                            question.score(),
                            question.fixedOptionOrder(),
                            Objects.toString(row.get("chapter"), null),
                            Objects.toString(row.get("knowledge"), null),
                            question.python(),
                            question.diagram());
                    return configure(frozen, configured.get(questionId.toString()));
                  })
              .toList();
      if (quota != null) {
        var actual = new ArrayList<SmartPaperQuota.Candidate>();
        for (int index = 0; index < questions.size(); index++) {
          var question = questions.get(index);
          var row = rows.get(numericIds.get(index));
          actual.add(new SmartPaperQuota.Candidate(question.id(), Objects.toString(question.chapter(), "").trim(),
              question.type(), ((Number) row.get("difficulty")).intValue(), question.points()));
        }
        SmartPaperQuota.verify(quota, actual);
      }
    }
    validateImages(questions);
    return questions;
  }

  private static AnswerPaper.Question configure(
      AnswerPaper.Question question, Object configuration) {
    if (!(configuration instanceof Map<?, ?> settings)) return question;
    int points =
        settings.containsKey("score")
            ? integer(Map.of("score", Objects.toString(settings.get("score"), "")), "score", 1, 100)
            : question.points();
    if (question.python() != null && !question.python().manual() && points != question.points())
      throw new BusinessException("自动判分的补全题分值由题库中的各空分值决定");
    if (question.diagram() != null && points != question.points())
      throw new BusinessException("示意图填空题分值由题库中的各空分值决定");
    boolean fixed =
        settings.containsKey("fixedOptionOrder")
            ? Boolean.TRUE.equals(settings.get("fixedOptionOrder"))
            : question.fixedOptionOrder();
    return new AnswerPaper.Question(
        question.id(),
        question.type(),
        question.prompt(),
        question.options(),
        question.correct(),
        question.explanation(),
        question.image(),
        points,
        fixed && !question.type().equals("ordering") && question.diagram() == null,
        question.chapter(),
        question.knowledge(),
        question.python(),
        question.diagram());
  }

  void validateImages(List<AnswerPaper.Question> questions) {
    for (int index = 0; index < questions.size(); index++) {
      var question = questions.get(index);
      if (!media.available(question.image())
          || question.options().stream().anyMatch(option -> !media.available(option.image()))) {
        throw new BusinessException("第 " + (index + 1) + " 题有图片文件缺失，请补齐图片后重试");
      }
    }
  }

  static boolean dependsOnPosition(AnswerPaper.Question question) {
    return !question.type().equals("ordering")
        && (referencesPosition(question.prompt())
            || referencesPosition(question.explanation())
            || question.options().stream().anyMatch(option -> referencesPosition(option.text())));
  }

  private static boolean referencesPosition(String text) {
    return text != null && POSITION_REFERENCE.matcher(text).find();
  }

  static String answerRelease(Map<String, Object> body, String mode) {
    if (mode.equals("practice")) return "on_submit";
    if (body.get("answerRelease") == null) return "after_close";
    return choice(body, "answerRelease", "on_submit", "after_close");
  }

  static int maximumScore(List<AnswerPaper.Question> questions) {
    return questions.stream().mapToInt(AnswerPaper.Question::points).sum();
  }

  void checkPreview(Map<String, Object> body, List<AnswerPaper.Question> questions) {
    Object supplied = body.get("previewSignature");
    if (supplied != null && !signature(questions).equals(supplied)) {
      throw new BusinessException(HttpStatus.CONFLICT, "题目或分值已变化，请重新预览");
    }
  }

  String signature(List<AnswerPaper.Question> questions) {
    return digest(database.json(questions));
  }

  static String digest(String input) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
