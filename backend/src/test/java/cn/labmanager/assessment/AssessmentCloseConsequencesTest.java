package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AssessmentCloseConsequencesTest {
  private static final Instant NOW = Instant.parse("2026-12-01T09:00:00Z");

  @Test
  void endingThisClassOpensAutomaticResultsEvenDuringAnExtension() {
    var task = exam("after_class", "after_batch");
    task.put("effective_closes_at", NOW.plusSeconds(600).toString());
    assertEquals(new AssessmentCloseConsequences("visible", "visible", "answer_and_explanation"),
        AssessmentCloseConsequences.afterClosing(task, NOW));
    assertEquals(NOW.plusSeconds(600).toString(), task.get("effective_closes_at"));
  }

  @Test
  void distinguishesWaitingForGradeCheckAndManualRelease() {
    var task = exam("after_class", "manual");
    task.put("exam_grade_check_required", 1);
    assertEquals(new AssessmentCloseConsequences("grade_check", "after_score", "after_score_manual"),
        AssessmentCloseConsequences.afterClosing(task, NOW));
    task.put("exam_grades_verified_at", NOW.minusSeconds(10).toString());
    assertEquals(new AssessmentCloseConsequences("visible", "visible", "manual_release"),
        AssessmentCloseConsequences.afterClosing(task, NOW));
    task.remove("exam_grades_verified_at");
    task.put("exam_score_release", "manual");
    assertEquals(new AssessmentCloseConsequences("grade_check_and_release", "after_score", "after_score_manual"),
        AssessmentCloseConsequences.afterClosing(task, NOW));
  }

  @Test
  void honorsNeverReviewAndDisabledRankings() {
    var task = exam("manual", "never");
    task.put("leaderboard_enabled", 0);
    assertEquals(new AssessmentCloseConsequences("manual_release", "not_shown", "not_shown"),
        AssessmentCloseConsequences.afterClosing(task, NOW));
  }

  @Test
  void respectsLegacyAndPracticeFeedback() {
    var task = fields("mode", "exam", "purpose", "regular", "answer_release", "after_close",
        "leaderboard_enabled", 1);
    assertEquals(new AssessmentCloseConsequences("visible", "visible", "answer_and_explanation"),
        AssessmentCloseConsequences.afterClosing(task, NOW));
    task.put("mode", "practice");
    task.put("practice_feedback", "explanation_only");
    assertEquals(new AssessmentCloseConsequences("not_shown", "not_shown", "explanation_only"),
        AssessmentCloseConsequences.afterClosing(task, NOW));
    task.put("practice_feedback", "answer_only");
    assertEquals(new AssessmentCloseConsequences("not_shown", "not_shown", "answer_only"),
        AssessmentCloseConsequences.afterClosing(task, NOW));
    task.put("practice_feedback", "score_and_explanation");
    task.put("purpose", "correction");
    assertEquals(new AssessmentCloseConsequences("visible", "not_shown", "answer_and_explanation"),
        AssessmentCloseConsequences.afterClosing(task, NOW));
  }

  private Map<String, Object> exam(String score, String review) {
    return fields("mode", "exam", "purpose", "regular", "leaderboard_enabled", 1,
        "exam_score_release", score, "exam_review_release", review);
  }
}
