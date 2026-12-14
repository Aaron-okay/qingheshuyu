package cn.labmanager.assessment;

import static cn.labmanager.common.Values.choice;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

record ExamRelease(String scorePolicy, String reviewPolicy) {
  static final String SCORE_COLUMN = "ENUM('on_submit','after_class','manual') NULL";
  static final String REVIEW_COLUMN = "ENUM('after_batch','manual','never') NULL";
  static final String EXTENDED_CLOSE =
      """
      (SELECT MAX(extended.deadline_at) FROM assessment_attempt_links extension_link
       JOIN account_answer_attempts extended ON extended.id=extension_link.attempt_id
       WHERE extension_link.publication_id=%s.id AND extended.status='in_progress'
         AND extended.exam_extension_minutes>0)
      """
          .strip();
  static final String CLASS_CLOSE = effectiveClose("p");
  static final String CLASS_ENDED = "(" + CLASS_CLOSE + "<=UTC_TIMESTAMP(3))";
  private static final String LEGACY_OPEN =
      "(p.answer_release<>'after_close' OR " + CLASS_ENDED + ")";
  static final String SCORE_OPEN =
      """
      (CASE WHEN p.mode<>'exam' OR p.exam_score_release IS NULL THEN %s
         WHEN p.exam_score_release='on_submit' THEN 1
         WHEN p.exam_grade_check_required=1 AND p.exam_grades_verified_at IS NULL THEN 0
         WHEN p.exam_score_release='after_class' THEN %s
         ELSE p.exam_scores_released_at IS NOT NULL END)
      """
          .formatted(LEGACY_OPEN, CLASS_ENDED)
          .strip();
  static final String REVIEW_OPEN =
      """
      (%s AND CASE WHEN p.mode='practice' AND p.practice_feedback='score_only' THEN 0
         WHEN p.mode<>'exam' OR p.exam_review_release IS NULL THEN %s
         WHEN p.exam_review_release='after_batch' THEN %s
         WHEN p.exam_review_release='manual' THEN p.exam_review_released_at IS NOT NULL
         ELSE 0 END)
      """
          .formatted(SCORE_OPEN, LEGACY_OPEN, CLASS_ENDED)
          .strip();

  private static final DateTimeFormatter RELEASE_TIME =
      DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA).withZone(ZoneId.of("Asia/Shanghai"));

  static String readinessProjection() {
    return CLASS_ENDED + " class_ended," + SCORE_OPEN + " scores_open";
  }

  static String manualReviewBlock(Map<String, Object> exam) {
    if (!truth(exam.get("class_ended"))) {
      return "本班考试尚未结束（含个人延时）" + estimatedEnd(exam.get("effective_closes_at")) + "。";
    }
    return truth(exam.get("scores_open")) ? "" : "请先公布本班成绩，再开放答案与解析。";
  }

  private static String estimatedEnd(Object timestamp) {
    return timestamp == null
        ? ""
        : "，预计最晚 " + RELEASE_TIME.format(Instant.parse(timestamp.toString())) + " 结束";
  }

  private static String effectiveClose(String publicationAlias) {
    String close = publicationAlias + ".closes_at";
    // MySQL can type GREATEST/COALESCE as text unless the comparison result is cast.
    return "CAST(GREATEST("
        + close
        + ",COALESCE("
        + EXTENDED_CLOSE.formatted(publicationAlias)
        + ","
        + close
        + ")) AS DATETIME(3))";
  }

  static boolean requiresGradeCheck(Map<String, Object> body, ExamRelease policy) {
    if (policy.scorePolicy == null || "on_submit".equals(policy.scorePolicy)) return false;
    return Boolean.TRUE.equals(body.get("requireGradeReview"));
  }

  static ExamRelease fromRequest(Map<String, Object> body, String mode) {
    boolean usesSeparateSettings =
        body.get("examScoreRelease") != null || body.get("examReviewRelease") != null;
    if (!"exam".equals(mode) || (!usesSeparateSettings && body.get("answerRelease") != null))
      return new ExamRelease(null, null);
    return new ExamRelease(
        body.get("examScoreRelease") == null
            ? "after_class"
            : choice(body, "examScoreRelease", "on_submit", "after_class", "manual"),
        automaticReviewPolicy(body));
  }

  private static String automaticReviewPolicy(Map<String, Object> body) {
    if (body.get("examReviewRelease") == null) return "after_batch";
    String policy = choice(body, "examReviewRelease", "after_class", "after_batch", "manual", "never");
    // Reuse the legacy enum value in existing databases; it now follows the local class cutoff.
    return "after_class".equals(policy) ? "after_batch" : policy;
  }

  record Visibility(
      boolean scoreOpen, boolean reviewOpen, Long scoreAt, Long reviewAt, boolean never) {}

  static Visibility visibility(Map<String, Object> publication, boolean student, long now) {
    if (!student || publication == null) return new Visibility(true, true, null, null, false);

    long closesAt =
        epoch(publication.getOrDefault("effective_closes_at", publication.get("closes_at")));
    boolean classEnded =
        now >= closesAt
            || (!publication.containsKey("effective_closes_at")
                && "closed".equals(publication.get("status")));
    String scorePolicy = (String) publication.get("exam_score_release");
    String reviewPolicy = (String) publication.get("exam_review_release");
    if (!"exam".equals(publication.get("mode")) || scorePolicy == null || reviewPolicy == null) {
      boolean scheduled = "after_close".equals(publication.get("answer_release"));
      boolean open = !scheduled || classEnded;
      boolean scoreOnly = PracticeFeedback.forPublication(publication) == PracticeFeedback.SCORE_ONLY;
      return new Visibility(
          open, open && !scoreOnly, scheduled ? closesAt : null, scheduled && !scoreOnly ? closesAt : null, scoreOnly);
    }
    boolean awaitingCheck =
        !"on_submit".equals(scorePolicy)
            && truth(publication.get("exam_grade_check_required"))
            && publication.get("exam_grades_verified_at") == null;
    boolean scoreOpen =
        !awaitingCheck
            && switch (scorePolicy) {
              case "on_submit" -> true;
              case "after_class" -> classEnded;
              default -> publication.get("exam_scores_released_at") != null;
            };
    boolean never = "never".equals(reviewPolicy);
    boolean reviewOpen =
        scoreOpen
            && switch (reviewPolicy) {
              case "after_batch" -> classEnded;
              case "manual" -> publication.get("exam_review_released_at") != null;
              default -> false;
            };
    Long scoreAt = !awaitingCheck && "after_class".equals(scorePolicy) ? closesAt : null;
    Long reviewAt =
        "after_batch".equals(reviewPolicy) && (scoreOpen || scoreAt != null) ? closesAt : null;
    return new Visibility(scoreOpen, reviewOpen, scoreAt, reviewAt, never);
  }

  private static long epoch(Object value) {
    return Instant.parse(value.toString()).toEpochMilli();
  }

  static boolean truth(Object value) {
    return Boolean.TRUE.equals(value) || (value instanceof Number number && number.intValue() != 0);
  }
}
