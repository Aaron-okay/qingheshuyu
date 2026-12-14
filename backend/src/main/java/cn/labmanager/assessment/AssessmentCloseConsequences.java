package cn.labmanager.assessment;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

record AssessmentCloseConsequences(String score, String ranking, String review) {
  static AssessmentCloseConsequences afterClosing(Map<String, Object> task, Instant now) {
    var closed = new HashMap<>(task);
    closed.put("effective_closes_at", now.toString());
    var visibility = ExamRelease.visibility(closed, true, now.toEpochMilli());
    var feedback = PracticeFeedback.forPublication(task);
    boolean separateExamPolicy = "exam".equals(task.get("mode"))
        && task.get("exam_score_release") != null && task.get("exam_review_release") != null;
    boolean manualScore = separateExamPolicy && "manual".equals(task.get("exam_score_release"));
    boolean manualReview = separateExamPolicy && "manual".equals(task.get("exam_review_release"));
    String score = scoreStatus(task, feedback, visibility, separateExamPolicy, manualScore);
    String ranking = !"regular".equals(task.get("purpose"))
        || !ExamRelease.truth(task.get("leaderboard_enabled")) || "not_shown".equals(score)
            ? "not_shown"
            : "visible".equals(score) ? "visible" : "after_score";

    String review;
    if (visibility.reviewOpen()) {
      review = switch (feedback) {
        case FULL -> "answer_and_explanation";
        case SCORE_ONLY -> "not_shown";
        case EXPLANATION_ONLY -> "explanation_only";
        case ANSWER_ONLY -> "answer_only";
      };
    } else if (visibility.never()) {
      review = "not_shown";
    } else if (manualReview) {
      review = visibility.scoreOpen() ? "manual_release" : "after_score_manual";
    } else {
      review = "after_score";
    }
    return new AssessmentCloseConsequences(score, ranking, review);
  }

  private static String scoreStatus(Map<String, Object> task, PracticeFeedback feedback,
      ExamRelease.Visibility visibility, boolean separateExamPolicy, boolean manualScore) {
    if (!feedback.showsScore()) return "not_shown";
    if (visibility.scoreOpen()) return "visible";
    boolean waitingForGradeCheck = separateExamPolicy
        && ExamRelease.truth(task.get("exam_grade_check_required"))
        && task.get("exam_grades_verified_at") == null;
    if (waitingForGradeCheck) return manualScore ? "grade_check_and_release" : "grade_check";
    return "manual_release";
  }
}
