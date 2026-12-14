package cn.labmanager.assessment;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssessmentBankService {
  static final int DEFAULT_DIFFICULTY = 3;
  private static final int LIST_LIMIT = 1000;
  private static final String CHAPTER_KEY = "BINARY TRIM(chapter)";
  private static final String ACTIVE = "status='active' AND ";
  private final Database database;
  private final AccessControl access;
  private final ObjectMapper mapper;
  private final AssessmentMediaService media;

  public AssessmentBankService(
      Database database, AccessControl access, ObjectMapper mapper, AssessmentMediaService media) {
    this.database = database;
    this.access = access;
    this.mapper = mapper;
    this.media = media;
  }

  public String filter() {
    return ownerFilter(false);
  }

  private String ownerFilter(boolean mine) {
    var user = access.user();
    return !mine && user.role().equals("admin") ? "1=1" : "owner_id=" + user.id();
  }

  public List<Map<String, Object>> list() {
    return list(null);
  }

  public List<Map<String, Object>> list(String chapter) {
    return list(chapter, null, false);
  }

  public List<Map<String, Object>> list(String chapter, String courseId, boolean shared) {
    return list(chapter, courseId, shared, false);
  }

  public List<Map<String, Object>> list(String chapter, String courseId, boolean shared, boolean mine) {
    String chapterFilter = chapter == null ? "" : " AND " + CHAPTER_KEY + "=BINARY ?";
    Object[] parameters =
        chapter == null ? new Object[0] : new Object[] {chapterName(chapter, true)};
    var rows =
        database.list(
            "SELECT id,owner_id,course_id,shared_to_course,grade,chapter,knowledge,difficulty,body,revision FROM"
                + " assessment_bank_questions WHERE "
                + ACTIVE
                + viewFilter(courseId, shared, mine)
                + chapterFilter
                + " ORDER BY id DESC LIMIT "
                + LIST_LIMIT,
            parameters);
    for (var row : rows) row.put("body", database.parse(row.get("body").toString()));
    return rows;
  }

  public List<Map<String, Object>> chapters() {
    return chapters(null, false);
  }

  public List<Map<String, Object>> chapters(String courseId, boolean shared) {
    return chapters(courseId, shared, false);
  }

  public List<Map<String, Object>> chapters(String courseId, boolean shared, boolean mine) {
    // The visible name is the grouping key; binary grouping matches the UI's exact name comparison.
    return database.list(
        "SELECT CONVERT(chapter_key USING utf8mb4) AS name, question_count AS count,"
            + " single_course_id, course_count FROM ("
            + "SELECT "
            + CHAPTER_KEY
            + " AS chapter_key, COUNT(*) AS question_count,"
            + " COUNT(DISTINCT COALESCE(course_id,0)) AS course_count,"
            + " CASE WHEN COUNT(DISTINCT COALESCE(course_id,0))=1 THEN MAX(course_id)"
            + " ELSE NULL END AS single_course_id "
            + "FROM assessment_bank_questions WHERE "
            + ACTIVE
            + viewFilter(courseId, shared, mine)
            + " GROUP BY "
            + CHAPTER_KEY
            + ") AS active_chapters");
  }

  public Object courses() {
    return database.list("SELECT id,name FROM courses WHERE status='active' AND "
        + QuestionSharing.grantFilter(access.user(), "id") + " ORDER BY name,id");
  }

  String viewFilter(String courseId, boolean shared, boolean mine) {
    if (shared && (courseId == null || courseId.isBlank() || courseId.equals("unassigned")))
      throw new BusinessException("请先选择共享题库的科目");
    return (shared ? QuestionSharing.sharedFilter(access.user(), "") : "(" + ownerFilter(mine) + ")")
        + courseFilter(courseId);
  }

  private String courseFilter(String courseId) {
    if (courseId == null || courseId.isBlank()) return "";
    return courseId.equals("unassigned") ? " AND course_id IS NULL" : " AND course_id=" + id(courseId);
  }

  Map<String, Object> availableForPaper(long questionId) {
    return database.one("SELECT * FROM assessment_bank_questions WHERE id=? AND " + ACTIVE
        + readableFilter() + " FOR UPDATE", questionId);
  }

  private String readableFilter() {
    return "(" + filter() + " OR " + QuestionSharing.sharedFilter(access.user(), "") + ")";
  }

  Map<String, Map<String, Object>> listSelected(Set<String> ids) {
    String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
    var selected = new HashMap<String, Map<String, Object>>();
    for (var row : database.list(
        "SELECT id,owner_id,course_id,shared_to_course,grade,chapter,knowledge,difficulty,body,revision FROM assessment_bank_questions"
            + " WHERE " + ACTIVE + readableFilter() + " AND id IN (" + placeholders + ")",
        ids.toArray())) {
      row.put("body", database.parse(row.get("body").toString()));
      selected.put(row.get("id").toString(), row);
    }
    if (selected.size() != ids.size()) throw changedBank();
    return selected;
  }

  private static String chapterName(Object value, boolean allowEmpty) {
    if (!(value instanceof String name)) throw new BusinessException("请选择有效的题库");
    String normalized = name.trim();
    if (normalized.length() > 100 || (!allowEmpty && normalized.isEmpty())) {
      throw new BusinessException("题库名称不能为空且不得超过 100 字符");
    }
    return normalized;
  }

  private static BusinessException changedBank() {
    return new BusinessException(HttpStatus.CONFLICT, "题库内容已变更，请刷新后重新确认");
  }

  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public Map<String, Object> renameChapter(Map<String, Object> body) {
    String original = chapterName(body.get("chapter"), true);
    String replacement = chapterName(body.get("newName"), false);
    int expectedCount = integer(body, "count", 1, Integer.MAX_VALUE);
    if (original.equals(replacement)) throw new BusinessException("请输入不同的题库名称");
    Integer mergeTargetCount = body.containsKey("mergeTargetCount")
        ? integer(body, "mergeTargetCount", 1, Integer.MAX_VALUE) : null;
    String scope = ACTIVE + ownerFilter(Boolean.TRUE.equals(body.get("mine")))
        + courseFilter(Objects.toString(optionalText(body, "courseId", 32), "unassigned"));
    // Lock both groups in one order so a confirmation is checked against the rows it can move.
    var rows =
        database.list(
            "SELECT id, CASE WHEN " + CHAPTER_KEY + "=BINARY ? THEN 1 ELSE 0 END AS is_merge_target"
                + " FROM assessment_bank_questions WHERE " + scope + " AND (" + CHAPTER_KEY
                + "=BINARY ? OR " + CHAPTER_KEY + "=BINARY ?) ORDER BY id FOR UPDATE",
            replacement,
            original,
            replacement);
    long targetCount = rows.stream()
        .filter(row -> ((Number) row.get("is_merge_target")).intValue() == 1).count();
    if (rows.size() - targetCount != expectedCount) throw changedBank();
    if (targetCount > 0 && mergeTargetCount == null) {
      throw new BusinessException(
          HttpStatus.CONFLICT, "目前【" + replacement + "】已存在，请刷新后确认合并题库");
    }
    if (mergeTargetCount != null && targetCount != mergeTargetCount) throw changedBank();
    int changed =
        database.execute(
            "UPDATE assessment_bank_questions SET chapter=?,revision=revision+1 WHERE "
                + scope + " AND " + CHAPTER_KEY + "=BINARY ?",
            replacement,
            original);
    if (changed != expectedCount) throw changedBank();
    boolean merged = mergeTargetCount != null;
    access.audit(merged ? "merge_question_chapter" : "rename_question_chapter", "assessment_question", 0);
    return Map.of("name", replacement, "count", changed, "merged", merged, "totalCount", changed + targetCount);
  }

  @Transactional
  public Map<String, Object> archiveChapter(Map<String, Object> body) {
    String chapter = chapterName(body.get("chapter"), true);
    int expectedCount = integer(body, "count", 1, Integer.MAX_VALUE);
    int changed =
        database.execute(
            "UPDATE assessment_bank_questions SET status='archived',revision=revision+1 WHERE "
                + ACTIVE
                + ownerFilter(Boolean.TRUE.equals(body.get("mine")))
                + courseFilter(Objects.toString(optionalText(body, "courseId", 32), "unassigned"))
                + " AND "
                + CHAPTER_KEY
                + "=BINARY ?",
            chapter);
    if (changed != expectedCount) throw changedBank();
    access.audit("archive_question_chapter", "assessment_question", 0);
    return Map.of("count", changed);
  }

  @Transactional
  public Map<String, Object> archiveBatch(Map<String, Object> body) {
    if (!(body.get("items") instanceof List<?> items)
        || items.isEmpty()
        || items.size() > LIST_LIMIT) throw new BusinessException("请选择 1～1000 道题目");
    var revisions = new TreeMap<Long, Integer>();
    for (Object item : items) {
      if (!(item instanceof Map<?, ?> entry)) throw new BusinessException("所选题目无效");
      long questionId = id(entry.get("id"));
      int revision =
          integer(
              Map.of("revision", Objects.toString(entry.get("revision"), "")),
              "revision",
              1,
              Integer.MAX_VALUE);
      if (revisions.putIfAbsent(questionId, revision) != null)
        throw new BusinessException("所选题目不能重复");
    }
    String placeholders = String.join(",", Collections.nCopies(revisions.size(), "?"));
    String where = ACTIVE + filter() + " AND id IN (" + placeholders + ")";
    var ids = revisions.keySet().toArray();
    var rows =
        database.list(
            "SELECT id,revision FROM assessment_bank_questions WHERE "
                + where
                + " ORDER BY id FOR UPDATE",
            ids);
    if (rows.size() != revisions.size()
        || rows.stream()
            .anyMatch(
                row ->
                    !Objects.equals(
                        revisions.get(id(row.get("id"))),
                        ((Number) row.get("revision")).intValue()))) throw changedBank();
    int changed =
        database.execute(
            "UPDATE assessment_bank_questions SET status='archived',revision=revision+1 WHERE "
                + where,
            ids);
    if (changed != revisions.size()) throw changedBank();
    access.audit("archive_question_batch", "assessment_question", 0);
    return Map.of("count", changed);
  }

  public Map<String, Object> owned(long id) {
    return database.one(
        "SELECT * FROM assessment_bank_questions WHERE id=? AND status='active' AND "
            + filter()
            + " FOR UPDATE",
        id);
  }

  public AnswerPaper.Question validate(Map<String, Object> body, String key) {
    return validate(body, key, false);
  }

  AnswerPaper.Question validatePaperEdit(Map<String, Object> body, String key) {
    return validate(body, key, true);
  }

  private AnswerPaper.Question validate(Map<String, Object> body, String key, boolean paperEdit) {
    Object suppliedScore = body.get("score");
    if (suppliedScore instanceof Number number && number.doubleValue() != number.intValue())
      throw new BusinessException("分值必须是整数");
    AnswerPaper.Question question;
    try {
      question = mapper.convertValue(body, AnswerPaper.Question.class);
    } catch (IllegalArgumentException exception) {
      throw new BusinessException("题目内容格式不正确");
    }
    if (!List.of("single", "judgment", "ordering", PythonCompletion.TYPE, DiagramPlacement.TYPE)
        .contains(Objects.toString(question.type(), "")))
      throw new BusinessException("请选择有效的题型");
    String prompt = Objects.toString(question.prompt(), "").trim(), image = blank(question.image());
    if ((prompt.isBlank() && image == null) || prompt.length() > 5000)
      throw new BusinessException("题干须填写文字或上传图片，文字最多 5000 字");
    int score = question.points();
    if (score < 1 || score > 100) throw new BusinessException("每题分值须为 1～100 的整数");
    String explanation = Objects.toString(question.explanation(), "").trim();
    if (explanation.length() > 5000) throw new BusinessException("解析最多 5000 字");
    if (!paperEdit) media.requireOwned(image);
    if (PythonCompletion.TYPE.equals(question.type()))
      return new AnswerPaper.Question(key, question.type(), prompt, List.of(), null, explanation,
          image, score, false, null, null, PythonCompletion.validate(question.python(), score));
    if (question.options() == null
        || question.options().size() < 2
        || question.options().size() > 8) throw new BusinessException("每题须有 2～8 个选项或步骤");
    var options = new ArrayList<AnswerPaper.Option>();
    var ids = new HashSet<String>();
    for (var option : question.options()) {
      if (option == null) throw new BusinessException("选项不能为空");
      String text = Objects.toString(option.text(), "").trim(), optionImage = blank(option.image());
      if (option.id() == null
          || !option.id().matches("[a-zA-Z0-9_-]{1,40}")
          || !ids.add(option.id())) throw new BusinessException("选项编号重复或无效");
      if ((text.isBlank() && optionImage == null) || text.length() > 2000)
        throw new BusinessException("选项须填写文字或上传图片，文字最多 2000 字");
      if (!paperEdit) media.requireOwned(optionImage);
      options.add(new AnswerPaper.Option(option.id(), text, optionImage));
    }
    if (DiagramPlacement.TYPE.equals(question.type())) {
      var normalized = new AnswerPaper.Question(key, question.type(), prompt, options, question.correct(),
          explanation, image, score, false, null, null, null, question.diagram());
      DiagramPlacement.validateQuestion(normalized, ids);
      return normalized;
    }
    if (question.type().equals("judgment") && (!ids.equals(Set.of("true", "false"))))
      throw new BusinessException("判断题选项固定为正确和错误");
    if (question.correct() == null || question.correct().isNull())
      throw new BusinessException("请填写标准答案");
    var normalized =
        new AnswerPaper.Question(
            key, question.type(), prompt, options, question.correct(), explanation, image, score);
    AnswerPaper.validateResponse(normalized, normalized.correct());
    return normalized;
  }

  private static String blank(String value) {
    return value == null || value.isBlank() ? null : value;
  }

  static int difficulty(Object value, int fallback) {
    String supplied = Objects.toString(value, "").trim();
    if (supplied.isEmpty()) return fallback;
    try {
      int level = new java.math.BigDecimal(supplied).intValueExact();
      if (level >= 1 && level <= 5) return level;
    } catch (NumberFormatException | ArithmeticException ignored) {
      // Fractional and non-numeric values share the same validation message.
    }
    throw new BusinessException("难度须为 1～5 的整数，5 最难");
  }

  @Transactional
  public Map<String, Object> save(Long id, Map<String, Object> request) {
    var existing = id == null ? null : owned(id);
    var visibility = QuestionSharing.setting(database, access.user(), request, existing);
    if (existing != null
        && integer(request, "revision", 1, Integer.MAX_VALUE)
            != ((Number) existing.get("revision")).intValue())
      throw new BusinessException(HttpStatus.CONFLICT, "题目已被修改，请刷新后重试");
    if (!(request.get("body") instanceof Map<?, ?>)) throw new BusinessException("请填写题目");
    @SuppressWarnings("unchecked")
    var body = (Map<String, Object>) request.get("body");
    var question = validate(body, UUID.randomUUID().toString().replace("-", ""));
    String grade = Objects.toString(optionalText(request, "grade", 40), ""),
        chapter = Objects.toString(optionalText(request, "chapter", 100), ""),
        knowledge = Objects.toString(optionalText(request, "knowledge", 100), "");
    int difficulty =
        difficulty(
            request.get("difficulty"),
            existing == null
                ? DEFAULT_DIFFICULTY
                : ((Number) existing.get("difficulty")).intValue());
    if (id == null)
      id =
          database.insert(
              "assessment_bank_questions",
              fields(
                  "owner_id",
                  access.user().id(),
                  "course_id", visibility.courseId(),
                  "shared_to_course", visibility.shared() ? 1 : 0,
                  "grade",
                  grade,
                  "chapter",
                  chapter,
                  "knowledge",
                  knowledge,
                  "difficulty",
                  difficulty,
                  "body",
                  database.json(question)));
    else
      database.execute(
          "UPDATE assessment_bank_questions SET"
              + " grade=?,chapter=?,knowledge=?,difficulty=?,body=?,course_id=?,shared_to_course=?,revision=revision+1 WHERE id=?",
          grade,
          chapter,
          knowledge,
          difficulty,
          database.json(question),
          visibility.courseId(),
          visibility.shared() ? 1 : 0,
          id);
    access.audit(
        existing == null ? "create_question" : "update_question", "assessment_question", id);
    return Map.of("id", Long.toString(id));
  }

  @Transactional
  public void archive(long id) {
    owned(id);
    database.execute(
        "UPDATE assessment_bank_questions SET status='archived',revision=revision+1 WHERE id=?",
        id);
    access.audit("archive_question", "assessment_question", id);
  }
}
