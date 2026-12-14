package cn.labmanager.assessment;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ExamGradeService {
  private final Database database;
  private final AccessControl access;
  private final AnswerPaper paper;
  private final AssessmentLiveUpdates live;

  ExamGradeService(Database database, AccessControl access, AnswerPaper paper, AssessmentLiveUpdates live) {
    this.database = database;
    this.access = access;
    this.paper = paper;
    this.live = live;
  }

  private Map<String, Object> exam(long publicationId, boolean lock) {
    var row = database.one(
        "SELECT p.*,c.name class_name," + ExamRelease.CLASS_ENDED + " class_ended,"
            + ExamRelease.SCORE_OPEN + " scores_open FROM assessment_publications p"
            + " JOIN classes c ON c.id=p.class_id WHERE p.id=?" + (lock ? " FOR UPDATE" : ""),
        publicationId);
    access.classAccess(id(row.get("class_id")));
    if (!"exam".equals(row.get("mode"))) throw new BusinessException("只支持核对考试成绩");
    return row;
  }

  private Map<String, Object> counts(long publicationId) {
    return database.one("""
        SELECT COUNT(*) roster,
               SUM(CASE WHEN a.id IS NULL THEN 1 ELSE 0 END) absent,
               SUM(CASE WHEN a.status='in_progress' THEN 1 ELSE 0 END) active,
               SUM(CASE WHEN a.status='submitted' THEN 1 ELSE 0 END) submitted,
               SUM(CASE WHEN a.status='submitted' AND a.total_score IS NULL THEN 1 ELSE 0 END) grading_pending,
               SUM(CASE WHEN a.status='submitted' AND a.submission_reason='timeout' THEN 1 ELSE 0 END) timed_out,
               SUM(CASE WHEN a.status='submitted' AND a.submission_reason='teacher_closed' THEN 1 ELSE 0 END) teacher_closed
        FROM assessment_publication_students roster
        LEFT JOIN account_answer_attempts a ON a.id=(
          SELECT MAX(link.attempt_id) FROM assessment_attempt_links link
          WHERE link.publication_id=roster.publication_id AND link.student_id=roster.student_id)
        WHERE roster.publication_id=?
        """, publicationId);
  }

  private boolean ready(Map<String, Object> exam, Map<String, Object> summary) {
    return ExamRelease.truth(exam.get("class_ended"))
        && ((Number) summary.getOrDefault("active", 0)).intValue() == 0
        && (!(summary.get("grading_pending") instanceof Number pending) || pending.intValue() == 0);
  }

  @Transactional(readOnly = true)
  public Map<String, Object> overview(long publicationId) {
    var exam = exam(publicationId, false);
    var summary = counts(publicationId);
    boolean ready = ready(exam, summary);
    boolean scoresOpen = ExamRelease.truth(exam.get("scores_open"));
    boolean makeup = "makeup".equals(exam.get("purpose"));
    long root = makeup ? id(exam.get("source_publication_id")) : publicationId;
    long pendingMakeup =
        database.count("""
          SELECT COUNT(DISTINCT roster.student_id)
          FROM assessment_publications makeup
          JOIN assessment_publication_students roster ON roster.publication_id=makeup.id
          WHERE makeup.source_publication_id=? AND makeup.purpose='makeup'
            AND NOT EXISTS (
              SELECT 1 FROM assessment_attempt_links link
              JOIN account_answer_attempts a ON a.id=link.attempt_id AND a.status='submitted'
              WHERE link.publication_id=makeup.id AND link.student_id=roster.student_id)
            AND (makeup.closes_at>UTC_TIMESTAMP(3) OR EXISTS (
              SELECT 1 FROM assessment_attempt_links link
              JOIN account_answer_attempts a ON a.id=link.attempt_id AND a.status='in_progress'
              WHERE link.publication_id=makeup.id AND link.student_id=roster.student_id))
          """, root);
    var adjustments = database.list(
        "SELECT question_key,policy,reason FROM assessment_exam_question_adjustments WHERE publication_id=?",
        publicationId).stream().collect(Collectors.toMap(row -> row.get("question_key").toString(), row -> row));
    var questions = paper.fromSnapshot(exam.get("paper_snapshot")).stream().map(question ->
        fields("id", question.id(), "prompt", question.prompt(), "points", question.points(),
            "adjustment", adjustments.get(question.id()))).toList();
    return fields(
        "title", exam.get("title"), "className", exam.get("class_name"),
        "maximumScore", exam.get("maximum_score"), "counts", summary, "pendingMakeup", pendingMakeup,
        "ready", ready, "scoresOpen", scoresOpen, "requiresCheck", ExamRelease.truth(exam.get("exam_grade_check_required")),
        "verifiedAt", exam.get("exam_grades_verified_at"), "questions", questions,
        "canAdjust", ready && !scoresOpen && ((Number) summary.get("submitted")).intValue() > 0,
        "officialRows", makeup ? List.of() : officialRows(publicationId));
  }

  @Transactional
  public void confirm(long publicationId) {
    var exam = exam(publicationId, true);
    if (exam.get("exam_grades_verified_at") != null) return;
    if (!ExamRelease.truth(exam.get("exam_grade_check_required")))
      throw new BusinessException("这场考试没有设置公布前核对");
    if (!ready(exam, counts(publicationId))) throw new BusinessException("请等本班考生全部结束及人工批改完成后再核对");
    database.execute(
        "UPDATE assessment_publications SET exam_grades_verified_at=UTC_TIMESTAMP(3) WHERE id=?", publicationId);
    access.audit("verify_exam_grades", "assessment_publication", publicationId);
    live.changed(publicationId, true, true);
  }

  private record Adjustment(
      String questionId, String policy, int points, int beforeMaximum, int afterMaximum,
      String token, List<Map<String, Object>> changes) {
    Map<String, Object> preview() {
      return fields("token", token, "beforeMaximum", beforeMaximum, "afterMaximum", afterMaximum,
          "submitted", changes.size(), "affected", changes.stream()
              .filter(change -> !change.get("before").equals(change.get("after")) || beforeMaximum != afterMaximum)
              .count(), "changes", changes);
    }
  }

  private Adjustment adjustment(long publicationId, Map<String, Object> request, boolean lock) {
    var exam = exam(publicationId, lock);
    if (!ready(exam, counts(publicationId))) throw new BusinessException("请等本班考试及个人延时结束、全部答卷结算后再调整");
    if (ExamRelease.truth(exam.get("scores_open"))) throw new BusinessException("成绩已向学生开放，不允许在这里覆盖");
    String questionId = text(request, "questionId", 80);
    String policy = choice(request, "policy", "award", "exclude");
    var question = paper.fromSnapshot(exam.get("paper_snapshot")).stream()
        .filter(candidate -> candidate.id().equals(questionId)).findFirst()
        .orElseThrow(() -> new BusinessException("所选题目不属于本场考试"));
    var existing = database.list(
        "SELECT policy FROM assessment_exam_question_adjustments WHERE publication_id=? AND question_key=?",
        publicationId, questionId);
    boolean wasExcluded = !existing.isEmpty() && "exclude".equals(existing.get(0).get("policy"));
    int beforeMaximum = ((Number) exam.get("maximum_score")).intValue();
    int afterMaximum = beforeMaximum + (wasExcluded ? question.points() : 0)
        - ("exclude".equals(policy) ? question.points() : 0);
    if (afterMaximum < 1) throw new BusinessException("不能把试卷满分降为 0；可改为给全体送分");
    var responses = database.list("""
        SELECT a.id attempt_id,a.total_score,r.score question_score,roster.name_snapshot student_name
        FROM assessment_attempt_links link
        JOIN assessment_publication_students roster
          ON roster.publication_id=link.publication_id AND roster.student_id=link.student_id
        JOIN account_answer_attempts a ON a.id=link.attempt_id AND a.status='submitted' AND a.total_score IS NOT NULL
        LEFT JOIN account_answer_responses r ON r.attempt_id=a.id AND r.question_key=?
        WHERE link.publication_id=? ORDER BY a.id
        """, questionId, publicationId);
    if (responses.isEmpty()) throw new BusinessException("没有可核算的已交卷答卷");
    int newPoints = "award".equals(policy) ? question.points() : 0;
    var changes = responses.stream().map(row -> {
      int oldTotal = ((Number) row.get("total_score")).intValue();
      int oldPoints = row.get("question_score") instanceof Number value ? value.intValue() : 0;
      return fields("attemptId", row.get("attempt_id"), "studentName", row.get("student_name"),
          "before", oldTotal, "after", oldTotal - oldPoints + newPoints);
    }).toList();
    String token = AssessmentPaperService.digest(database.json(
        List.of(publicationId, questionId, policy, existing, beforeMaximum, afterMaximum, responses)));
    return new Adjustment(questionId, policy, newPoints, beforeMaximum, afterMaximum, token, changes);
  }

  @Transactional(readOnly = true)
  public Map<String, Object> preview(long publicationId, Map<String, Object> request) {
    return adjustment(publicationId, request, false).preview();
  }

  @Transactional
  public void apply(long publicationId, Map<String, Object> request) {
    var change = adjustment(publicationId, request, true);
    if (!change.token().equals(text(request, "token", 64)))
      throw new BusinessException(HttpStatus.CONFLICT, "成绩数据已变化，请重新预览");
    String reason = text(request, "reason", 500);
    for (var row : change.changes()) {
      long attemptId = id(row.get("attemptId"));
      database.execute("""
          INSERT INTO account_answer_responses(attempt_id,question_key,is_correct,score)
          VALUES(?,?,0,?) ON DUPLICATE KEY UPDATE score=VALUES(score)
          """, attemptId, change.questionId(), change.points());
      database.execute("UPDATE account_answer_attempts SET total_score=?,revision=revision+1 WHERE id=?",
          row.get("after"), attemptId);
    }
    database.execute("""
        INSERT INTO assessment_exam_question_adjustments(publication_id,question_key,policy,reason,actor_id)
        VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE policy=VALUES(policy),reason=VALUES(reason),actor_id=VALUES(actor_id)
        """, publicationId, change.questionId(), change.policy(), reason, access.user().id());
    database.execute("UPDATE assessment_publications SET maximum_score=?,exam_grades_verified_at=NULL WHERE id=?",
        change.afterMaximum(), publicationId);
    AssessmentRankingStore.advanceVersion(database, publicationId);
    live.changed(publicationId, true, true);
    access.audit("adjust_exam_question_" + change.policy(), "assessment_publication", publicationId);
  }

  private List<Map<String, Object>> officialRows(long publicationId) {
    var candidates = database.list("""
        SELECT link.student_id,a.id attempt_id,p.title,p.purpose,a.total_score,p.maximum_score
        FROM assessment_publications p
        JOIN assessment_attempt_links link ON link.publication_id=p.id
        JOIN account_answer_attempts a ON a.id=link.attempt_id AND a.status='submitted'
        WHERE p.id=? OR (p.source_publication_id=? AND p.purpose='makeup')
        ORDER BY p.id,a.id
        """, publicationId, publicationId).stream()
        .collect(Collectors.groupingBy(row -> row.get("student_id").toString()));
    var rows = database.list("""
        SELECT roster.student_id,roster.name_snapshot student_name,roster.student_no_snapshot student_no,
               chosen.attempt_id official_attempt_id,chosen.reason
        FROM assessment_publication_students roster
        LEFT JOIN assessment_exam_official_grades chosen
          ON chosen.publication_id=roster.publication_id AND chosen.student_id=roster.student_id
        WHERE roster.publication_id=? ORDER BY roster.student_id
        """, publicationId);
    for (var row : rows) {
      var choices = candidates.getOrDefault(row.get("student_id").toString(), List.of());
      row.put("candidates", choices);
      if (row.get("official_attempt_id") == null) {
        choices.stream().filter(candidate -> !"makeup".equals(candidate.get("purpose"))).findFirst()
            .ifPresent(original -> row.put("official_attempt_id", original.get("attempt_id")));
      }
    }
    return rows;
  }

  @Transactional
  public void selectOfficial(long publicationId, Map<String, Object> body) {
    var exam = exam(publicationId, true);
    if ("makeup".equals(exam.get("purpose"))) throw new BusinessException("请回到原考试选择正式成绩");
    long studentId = id(body.get("studentId"));
    long chosen = id(body.get("attemptId"));
    String reason = text(body, "reason", 500);
    if (database.count("""
        SELECT COUNT(*) FROM assessment_publication_students roster
        JOIN assessment_attempt_links link ON link.student_id=roster.student_id
        JOIN assessment_publications p ON p.id=link.publication_id
        JOIN account_answer_attempts a ON a.id=link.attempt_id AND a.status='submitted' AND a.total_score IS NOT NULL
        WHERE roster.publication_id=? AND roster.student_id=? AND a.id=?
          AND (p.id=roster.publication_id OR
               (p.source_publication_id=roster.publication_id AND p.purpose='makeup'))
        """, publicationId, studentId, chosen) != 1)
      throw new BusinessException("只能选择该生本场原考或补测中已完成判分的答卷");
    database.execute("""
        INSERT INTO assessment_exam_official_grades(publication_id,student_id,attempt_id,actor_id,reason)
        VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE attempt_id=VALUES(attempt_id),
          actor_id=VALUES(actor_id),reason=VALUES(reason)
        """, publicationId, studentId, chosen, access.user().id(), reason);
    access.audit("select_official_exam_grade", "answer_attempt", chosen);
  }
}
