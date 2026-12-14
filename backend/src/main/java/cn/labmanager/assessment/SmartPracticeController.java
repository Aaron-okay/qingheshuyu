package cn.labmanager.assessment;

import static cn.labmanager.assessment.AnswerWorkspaceService.FREE_PRACTICE_VERSION;
import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.security.SecureRandom;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/student-assessment/smart-practice")
class SmartPracticeController {
  private static final Pattern BANK_KEY =
      Pattern.compile("q([0-9]{1,19})v[0-9]+(?:e[0-9a-f]{24})?");
  private static final int SOURCE_PAPER_LIMIT = 60;
  private final Database database;
  private final AccessControl access;
  private final AnswerPaper paper;
  private final AnswerWorkspaceService workspace;
  private final AssessmentMediaService media;
  private final SecureRandom random = new SecureRandom();

  SmartPracticeController(
      Database database,
      AccessControl access,
      AnswerPaper paper,
      AnswerWorkspaceService workspace,
      AssessmentMediaService media) {
    this.database = database;
    this.access = access;
    this.paper = paper;
    this.workspace = workspace;
    this.media = media;
  }

  @GetMapping
  @Transactional(readOnly = true)
  public Object history(
      @RequestParam(defaultValue = "free") String track,
      @RequestParam(defaultValue = "") String chapter) {
    long ownerId = access.user().id();
    StudentStudyService.requireOutsideExam(database, ownerId, "智能练习");
    var attempts =
        database.list(
            "SELECT id,status,started_at,submitted_at,total_score,correct_count,paper_snapshot"
                + " FROM account_answer_attempts WHERE owner_id=? AND paper_version=?"
                + " ORDER BY (status='in_progress') DESC,id DESC LIMIT 21",
            ownerId,
            FREE_PRACTICE_VERSION);
    var history = new ArrayList<Map<String, Object>>();
    Object active = null;
    for (var row : attempts) {
      if ("in_progress".equals(row.get("status"))) {
        active = row.get("id");
      } else if ("submitted".equals(row.get("status")) && history.size() < 20) {
        var questions = paper.fromSnapshot(row.get("paper_snapshot"));
        history.add(
            fields(
                "id",
                row.get("id"),
                "submittedAt",
                row.get("submitted_at"),
                "totalScore",
                row.get("total_score"),
                "questionCount",
                questions.size(),
                "maximumScore",
                questions.stream().mapToInt(AnswerPaper.Question::points).sum()));
      }
    }
    var base =
        active == null
            ? pool(ownerId)
            : List.<SmartQuestionPlan.Candidate<AnswerPaper.Question>>of();
    var chapters =
        base.stream()
            .map(i -> Objects.toString(i.value().chapter(), "").strip())
            .filter(x -> !x.isBlank())
            .distinct()
            .sorted()
            .toList();
    var available = selectPool(ownerId, base, track, chapter);
    var availability = SmartQuestionPlan.availability(available);
    var topics = new TreeMap<String, List<SmartQuestionPlan.Candidate<AnswerPaper.Question>>>();
    for (var item : available) {
      var label = topic(item.value());
      if (!label.isBlank() && SmartQuestionPlan.TYPES.containsKey(item.type()))
        topics.computeIfAbsent(label, k -> new ArrayList<>()).add(item);
    }
    var inventory =
        topics.entrySet().stream()
            .map(
                e ->
                    fields(
                        "label", e.getKey(), "rows", SmartQuestionPlan.availability(e.getValue())))
            .toList();
    return fields(
        "activeAttemptId",
        active,
        "history",
        history,
        "availability",
        availability,
        "topics",
        inventory,
        "chapters",
        chapters,
        "sourceState",
        active != null
            ? "resumable"
            : !availability.isEmpty() ? "ready" : emptySourceState(ownerId));
  }

  @GetMapping("/progress")
  @Transactional(readOnly = true)
  public Object progress() {
    long user = access.user().id();
    StudentStudyService.requireOutsideExam(database, user, "自主学习档案");
    return database.one(
        """
SELECT COUNT(DISTINCT a.id) sessions,COUNT(r.question_key) total,
  COALESCE(SUM(r.is_correct=1),0) correct,COUNT(DISTINCT DATE(DATE_ADD(a.submitted_at,INTERVAL 8 HOUR))) days_count
FROM account_answer_attempts a LEFT JOIN account_answer_responses r ON r.attempt_id=a.id AND r.is_correct IS NOT NULL
WHERE a.owner_id=? AND a.paper_version=? AND a.status='submitted'
""",
        user,
        FREE_PRACTICE_VERSION);
  }

  @PostMapping
  @Transactional
  public Object start(@RequestBody Map<String, Object> request) {
    var user = access.user();
    database.one("SELECT id FROM users WHERE id=? FOR UPDATE", user.id());
    StudentStudyService.requireOutsideExam(database, user.id(), "智能练习");
    var active =
        database.list(
            "SELECT id FROM account_answer_attempts WHERE owner_id=? AND paper_version=?"
                + " AND status='in_progress' FOR UPDATE",
            user.id(),
            FREE_PRACTICE_VERSION);
    if (!active.isEmpty()) return active.get(0);
    if (!(request.get("types") instanceof List<?> kinds) || kinds.isEmpty() || kinds.size() > 3)
      throw new BusinessException("请至少选择一种题型");
    Set<String> types = new HashSet<>();
    for (Object kind : kinds) types.add(SmartQuestionPlan.type(kind));
    int count = integer(request, "count", 1, 50);
    Integer difficulty = SmartQuestionPlan.difficulty(request.get("difficulty"));
    String focus = Objects.toString(optionalText(request, "topic", 100), "").strip();
    String track = Objects.toString(request.get("track"), "free");
    var eligible =
        selectPool(user.id(), pool(user.id()), track, Objects.toString(request.get("chapter"), ""))
            .stream()
            .filter(c -> focus.isEmpty() || focus.equals(topic(c.value())))
            .toList();
    var selected = SmartQuestionPlan.pick(eligible, types, difficulty, count, random);
    return workspace.createFreePractice(
        user.id(), selected, track.equals("mock") ? integer(request, "minutes", 1, 120) : 0);
  }

  @GetMapping("/{attemptId}")
  public Object read(@PathVariable long attemptId) {
    return workspace.readFreePractice(attemptId);
  }

  private String emptySourceState(long ownerId) {
    var scope =
        database.one(
            """
            SELECT COUNT(*) assigned,
              COUNT(CASE WHEN p.practice_feedback='score_and_explanation'
                         AND p.closes_at<=UTC_TIMESTAMP(3) THEN 1 END) ended,
              COUNT(CASE WHEN p.practice_feedback='score_and_explanation'
                         AND p.closes_at>UTC_TIMESTAMP(3) THEN 1 END) scheduled
            FROM assessment_publications p
            JOIN assessment_publication_students r ON r.publication_id=p.id
            JOIN users u ON u.student_id=r.student_id
            WHERE u.id=? AND p.mode='practice' AND p.purpose='regular'
            """,
            ownerId);
    if (((Number) scope.get("ended")).longValue() > 0) return "no_eligible_questions";
    if (((Number) scope.get("scheduled")).longValue() > 0) return "awaiting_end";
    return ((Number) scope.get("assigned")).longValue() > 0
        ? "feedback_not_open"
        : "no_assigned_practice";
  }

  private List<SmartQuestionPlan.Candidate<AnswerPaper.Question>> pool(long ownerId) {
    // A free draw must not expose an unpublished bank question or bypass assigned-paper feedback.
    var sources =
        database.list(
            "SELECT p.paper_snapshot FROM assessment_publications p JOIN"
                + " assessment_publication_students r ON r.publication_id=p.id JOIN users u ON"
                + " u.student_id=r.student_id WHERE u.id=? AND p.mode='practice' AND"
                + " p.purpose='regular' AND p.practice_feedback='score_and_explanation' AND"
                + " p.closes_at<=UTC_TIMESTAMP(3) ORDER BY p.closes_at DESC,p.id DESC LIMIT "
                + SOURCE_PAPER_LIMIT,
            ownerId);
    var unique = new LinkedHashMap<String, AnswerPaper.Question>();
    var bankKeys = new HashMap<String, String>();
    for (var source : sources) {
      for (var question : paper.fromSnapshot(source.get("paper_snapshot"))) {
        if (question.python() != null) continue;
        var key = BANK_KEY.matcher(question.id());
        String bankId = key.matches() ? key.group(1) : null;
        if (bankId != null) bankKeys.put("bank:" + bankId, bankId);
        unique.putIfAbsent(
            bankId == null ? "snapshot:" + question.id() : "bank:" + bankId, question);
      }
    }
    for (var row : StudyAccessController.authorized(database, ownerId)) {
      String id = row.get("id").toString();
      var q = paper.fromSnapshot("[" + row.get("body") + "]").get(0);
      if (q.python() != null
          || q.diagram() != null
          || !SmartQuestionPlan.TYPES.containsKey(q.type())) continue;
      bankKeys.put("bank:" + id, id);
      unique.put(
          "bank:" + id,
          new AnswerPaper.Question(
              "q" + id + "v" + row.get("revision"),
              q.type(),
              q.prompt(),
              q.options(),
              q.correct(),
              q.explanation(),
              q.image(),
              q.score(),
              q.fixedOptionOrder(),
              Objects.toString(row.get("chapter"), ""),
              Objects.toString(row.get("knowledge"), "")));
    }
    if (!unique.isEmpty()) {
      var denied = StudyAccessController.examIds(database);
      unique
          .entrySet()
          .removeIf(e -> denied.contains(StudyAccessController.bankId(e.getValue().id())));
    }
    Map<String, Integer> difficultyById = new HashMap<>();
    if (!bankKeys.isEmpty()) {
      var ids = bankKeys.values();
      for (var row :
          database.list(
              "SELECT id,difficulty,status FROM assessment_bank_questions WHERE id IN ("
                  + String.join(",", Collections.nCopies(ids.size(), "?"))
                  + ")",
              ids.toArray())) {
        Object difficulty = row.get("difficulty");
        difficultyById.put(
            row.get("id").toString(),
            "active".equals(row.get("status")) ? ((Number) difficulty).intValue() : 0);
      }
    }
    var candidates = new ArrayList<SmartQuestionPlan.Candidate<AnswerPaper.Question>>();
    var imageAvailability = new HashMap<String, Boolean>();
    unique.forEach(
        (key, question) -> {
          int difficulty =
              difficultyById.getOrDefault(
                  bankKeys.get(key), AssessmentBankService.DEFAULT_DIFFICULTY);
          if (difficulty == 0
              || !available(question.image(), imageAvailability)
              || question.options().stream()
                  .anyMatch(option -> !available(option.image(), imageAvailability))) return;
          candidates.add(new SmartQuestionPlan.Candidate<>(question, question.type(), difficulty));
        });
    return candidates;
  }

  private List<SmartQuestionPlan.Candidate<AnswerPaper.Question>> selectPool(
      long user,
      List<SmartQuestionPlan.Candidate<AnswerPaper.Question>> source,
      String track,
      String chapter) {
    if (!Set.of("free", "daily", "wrong", "favorite", "recommend", "mock").contains(track))
      throw new BusinessException("请选择有效练习方式");
    var pool = new ArrayList<>(source);
    pool.removeIf(
        c ->
            !SmartQuestionPlan.TYPES.containsKey(c.type())
                || (!chapter.isBlank()
                    && !chapter.equals(Objects.toString(c.value().chapter(), "").strip())));
    if (pool.isEmpty()) return pool;
    if (track.equals("favorite")) {
      var ids = new HashSet<String>();
      for (var r :
          database.list(
              "SELECT question_key FROM student_question_favorites WHERE owner_id=?", user))
        ids.add(r.get("question_key").toString());
      pool.removeIf(c -> !ids.contains(c.value().id()));
    }
    if (track.equals("daily")) {
      long day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toEpochDay();
      pool.sort(Comparator.comparing(c -> c.value().id()));
      Collections.shuffle(pool, new Random(day * 100003L + user));
      return pool.subList(0, Math.min(5, pool.size()));
    }
    if (track.equals("wrong") || track.equals("recommend")) {
      var last = new HashMap<String, Boolean>();
      for (var r :
          database.list(
              """
SELECT r.question_key,r.is_correct FROM account_answer_attempts a
JOIN account_answer_responses r ON r.attempt_id=a.id
LEFT JOIN assessment_attempt_links l ON l.attempt_id=a.id
LEFT JOIN assessment_publications p ON p.id=l.publication_id
WHERE a.owner_id=? AND a.status='submitted' AND a.total_score IS NOT NULL AND r.is_correct IS NOT NULL
AND (a.paper_version=? OR (p.mode='practice' AND p.practice_feedback='score_and_explanation'
  AND p.closes_at<=UTC_TIMESTAMP(3)))
ORDER BY a.submitted_at DESC,a.id DESC LIMIT 3000
""",
              user,
              FREE_PRACTICE_VERSION))
        last.putIfAbsent(r.get("question_key").toString(), ExamRelease.truth(r.get("is_correct")));
      if (track.equals("wrong"))
        pool.removeIf(c -> !Boolean.FALSE.equals(last.get(c.value().id())));
      else {
        var weak = new HashSet<String>();
        for (var c : pool)
          if (Boolean.FALSE.equals(last.get(c.value().id())) && !topic(c.value()).isBlank())
            weak.add(topic(c.value()));
        pool.sort(Comparator.comparing(c -> c.value().id()));
        Collections.shuffle(
            pool,
            new Random(
                user + java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toEpochDay()));
        pool.sort(
            Comparator.comparingInt(
                c -> priority(last.get(c.value().id()), weak.contains(topic(c.value())))));
        return pool.subList(0, Math.min(10, pool.size()));
      }
    }
    return pool;
  }

  static int priority(Boolean right, boolean weak) {
    return Boolean.FALSE.equals(right) ? 0 : right == null ? (weak ? 1 : 2) : 3;
  }

  static String topic(AnswerPaper.Question q) {
    String label = Objects.toString(q.knowledge(), "").strip();
    return label.isBlank() ? Objects.toString(q.chapter(), "").strip() : label;
  }

  private boolean available(String image, Map<String, Boolean> cache) {
    return cache.computeIfAbsent(image, media::available);
  }
}
