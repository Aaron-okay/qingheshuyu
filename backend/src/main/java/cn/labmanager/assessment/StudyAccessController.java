package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.boot.CommandLineRunner;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/assessment/independent-study")
public class StudyAccessController implements CommandLineRunner {
  private final Database db;
  private final AccessControl access;

  public StudyAccessController(Database db, AccessControl access) {
    this.db = db;
    this.access = access;
  }

  @Override
  public void run(String... args) {
    if (db.count(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND"
                + " table_name='independent_study_grants'")
        == 0)
      db.execute(
          """
CREATE TABLE IF NOT EXISTS independent_study_grants (
 class_id BIGINT NOT NULL,
 question_id BIGINT NOT NULL,
 teacher_id BIGINT NOT NULL,
 question_revision INT NOT NULL,
 opens_at DATETIME(3) NOT NULL,
 closes_at DATETIME(3) NOT NULL,
 PRIMARY KEY(class_id,question_id,teacher_id),
 KEY idx_study_teacher(teacher_id,class_id,closes_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
""");
  }

  public record Item(long id, int revision) {}

  public record Grant(
      List<Long> classes, List<Item> questions, Instant opensAt, Instant closesAt) {}

  private static final Pattern KEY = Pattern.compile("^q([0-9]+)v[0-9]+.*$");

  static String bankId(String key) {
    var m = KEY.matcher(key);
    return m.matches() ? m.group(1) : null;
  }

  // Exclude bank identities across revisions and paper-specific edits.
  static Set<String> examIds(Database db) {
    var ids = new HashSet<String>();
    for (var r :
        db.list(
            """
SELECT JSON_EXTRACT(paper_snapshot,'$[*].id') ids FROM assessment_publications WHERE mode='exam'
UNION ALL SELECT JSON_EXTRACT(paper_snapshot,'$[*].id') ids FROM assessment_paper_drafts WHERE mode='exam'
""")) {
      if (r.get("ids") == null) continue;
      for (var key : (List<?>) db.parse(r.get("ids").toString())) {
        String id = bankId(key.toString());
        if (id != null) ids.add(id);
      }
    }
    return ids;
  }

  @PostMapping
  @Transactional
  public void grant(@RequestBody Grant g) {
    if (g.classes() == null
        || g.classes().isEmpty()
        || g.classes().size() > 50
        || g.questions() == null
        || g.questions().isEmpty()
        || g.questions().size() > 500
        || g.classes().size() * g.questions().size() > 2500)
      throw new BusinessException("请选择班级与题目，单次最多 500 题、50 个班、2500 条授权");
    var start = g.opensAt() == null ? Instant.now() : g.opensAt();
    if (g.closesAt() == null
        || !g.closesAt().isAfter(start)
        || !g.closesAt().isAfter(Instant.now())
        || g.closesAt().isAfter(Instant.now().plusSeconds(366L * 86400)))
      throw new BusinessException("请设置有效开放时间，最晚一年后结束");
    long teacher = access.user().id();
    var classes = new TreeSet<>(g.classes());
    for (long id : classes) access.classAccess(id);
    var excluded = examIds(db);
    for (var q : g.questions().stream().sorted(Comparator.comparingLong(Item::id)).toList()) {
      if (excluded.contains(Long.toString(q.id())))
        throw new BusinessException("所选题目包含考试卷或考试草稿用题，请取消勾选后重试");
      var row =
          db.one(
              "SELECT revision,JSON_UNQUOTE(JSON_EXTRACT(body,'$.type')) kind FROM"
                  + " assessment_bank_questions WHERE owner_id=? AND id=? AND status='active' FOR"
                  + " UPDATE",
              teacher,
              q.id());
      if (((Number) row.get("revision")).intValue() != q.revision()
          || !SmartQuestionPlan.TYPES.containsKey(row.get("kind")))
        throw new BusinessException("题目已更新或题型不支持，请选择最新的单选、判断、排序题");
      for (long id : classes)
        db.execute(
            """
INSERT INTO independent_study_grants(class_id,question_id,teacher_id,question_revision,opens_at,closes_at)
VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE question_revision=VALUES(question_revision),
opens_at=VALUES(opens_at),closes_at=VALUES(closes_at)
""",
            id,
            q.id(),
            teacher,
            q.revision(),
            Timestamp.from(start),
            Timestamp.from(g.closesAt()));
    }
    access.audit("study_grant", "user", teacher);
  }

  @DeleteMapping("/{classId}/{questionId}")
  @Transactional
  public void revoke(@PathVariable long classId, @PathVariable long questionId) {
    access.classAccess(classId);
    db.execute(
        "DELETE FROM independent_study_grants WHERE class_id=? AND question_id=? AND teacher_id=?",
        classId,
        questionId,
        access.user().id());
    access.audit("study_revoke", "class", classId);
  }

  @GetMapping("/{classId}")
  @Transactional(readOnly = true)
  public Object overview(@PathVariable long classId) {
    access.classAccess(classId);
    var grants =
        db.list(
            """
SELECT g.question_id,g.opens_at,g.closes_at,q.chapter,q.knowledge,
LEFT(JSON_UNQUOTE(JSON_EXTRACT(q.body,'$.prompt')),100) prompt,
CASE WHEN q.status<>'active' OR q.revision<>g.question_revision THEN '题目已变更'
WHEN g.closes_at<=UTC_TIMESTAMP() THEN '已到期' WHEN g.opens_at>UTC_TIMESTAMP() THEN '待开放'
ELSE '开放中' END state
FROM independent_study_grants g JOIN assessment_bank_questions q ON q.id=g.question_id AND q.owner_id=g.teacher_id
WHERE g.teacher_id=? AND g.class_id=? ORDER BY g.closes_at DESC,g.question_id
""",
            access.user().id(),
            classId);
    if (!grants.isEmpty()) {
      var excluded = examIds(db);
      for (var row : grants)
        if (excluded.contains(row.get("question_id"))) row.put("state", "考试隔离");
    }
    var roster =
        db.list(
            """
SELECT s.id,s.name,COUNT(DISTINCT a.id) sessions,COUNT(r.question_key) total,
COALESCE(SUM(r.is_correct=1),0) correct
FROM class_enrollments e JOIN students s ON e.student_id=s.id
LEFT JOIN users u ON u.student_id=s.id AND u.role='student'
LEFT JOIN account_answer_attempts a ON a.owner_id=u.id AND a.paper_version=? AND a.status='submitted'
  AND a.submitted_at>=UTC_TIMESTAMP()-INTERVAL 7 DAY AND a.started_at>=e.joined_at
LEFT JOIN account_answer_responses r ON r.attempt_id=a.id AND r.is_correct IS NOT NULL
WHERE e.class_id=? AND e.left_at IS NULL AND s.status='active'
GROUP BY s.id,s.name ORDER BY sessions DESC,s.id
""",
            AnswerWorkspaceService.FREE_PRACTICE_VERSION,
            classId);
    // Only aggregate labelled mistakes from unchanged bank revisions; no peer answers leave the
    // service.
    var weak = new HashMap<Object, List<String>>();
    for (var row :
        db.list(
            """
SELECT e.student_id,TRIM(q.knowledge) topic,COUNT(*) misses
FROM class_enrollments e
JOIN users u ON u.student_id=e.student_id AND u.role='student'
JOIN account_answer_attempts a ON a.owner_id=u.id AND a.paper_version=? AND a.status='submitted'
  AND a.submitted_at>=UTC_TIMESTAMP()-INTERVAL 7 DAY AND a.started_at>=e.joined_at
JOIN account_answer_responses r ON r.attempt_id=a.id AND r.is_correct=0
JOIN assessment_bank_questions q ON q.id=CAST(SUBSTRING_INDEX(SUBSTRING(r.question_key,2),'v',1) AS UNSIGNED)
  AND BINARY r.question_key=BINARY CONCAT('q',q.id,'v',q.revision)
WHERE e.class_id=? AND e.left_at IS NULL AND TRIM(q.knowledge)<>''
GROUP BY e.student_id,TRIM(q.knowledge)
ORDER BY misses DESC,topic
""",
            AnswerWorkspaceService.FREE_PRACTICE_VERSION,
            classId)) {
      var list = weak.computeIfAbsent(row.get("student_id"), k -> new ArrayList<>());
      if (list.size() < 3) list.add(row.get("topic") + " × " + row.get("misses"));
    }
    for (var row : roster)
      row.put("weak", String.join("、", weak.getOrDefault(row.get("id"), List.of())));
    return Map.of("grants", grants, "students", roster);
  }

  static List<Map<String, Object>> authorized(Database db, long owner) {
    return db.list(
        """
        SELECT DISTINCT q.id,q.revision,q.chapter,q.knowledge,q.body
        FROM users u JOIN class_enrollments e ON e.student_id=u.student_id AND e.left_at IS NULL
        JOIN classes c ON c.id=e.class_id AND c.status='active'
        JOIN terms t ON t.id=c.term_id AND t.status='active'
        JOIN independent_study_grants g ON g.class_id=c.id
        JOIN users teacher ON teacher.id=g.teacher_id AND teacher.status='active'
        JOIN assessment_bank_questions q ON q.id=g.question_id AND q.owner_id=g.teacher_id
         AND q.status='active' AND q.revision=g.question_revision
        WHERE u.id=? AND u.role='student' AND e.joined_at<=UTC_TIMESTAMP(3)
         AND g.opens_at<=UTC_TIMESTAMP(3) AND g.closes_at>UTC_TIMESTAMP(3)
         AND (teacher.role='admin' OR (teacher.role='teacher' AND EXISTS(
          SELECT 1 FROM teacher_classes tc WHERE tc.user_id=g.teacher_id AND tc.class_id=c.id)))
        """,
        owner);
  }
}
