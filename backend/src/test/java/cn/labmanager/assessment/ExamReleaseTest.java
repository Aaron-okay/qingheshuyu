package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExamReleaseTest {
  private final Instant now = Instant.parse("2026-11-28T12:00:00Z");

  @Test
  void defaultsAreSeparateAndDoNotChangeOldPublications() {
    assertEquals(
        new ExamRelease("after_class", "after_batch"), ExamRelease.fromRequest(Map.of(), "exam"));
    assertFalse(ExamRelease.requiresGradeCheck(Map.of(), ExamRelease.fromRequest(Map.of(), "exam")));
    assertEquals("after_batch",
        ExamRelease.fromRequest(Map.of("examReviewRelease", "after_class"), "exam").reviewPolicy());
    assertEquals(
        new ExamRelease(null, null),
        ExamRelease.fromRequest(Map.of("answerRelease", "after_close"), "exam"));
    assertEquals(new ExamRelease(null, null), ExamRelease.fromRequest(Map.of(), "practice"));
  }

  @Test
  void publishesScoresAndReviewForFinishedClassEvenWhenAnotherClassHasNotFinished() {
    var publication =
        fields(
            "mode",
            "exam",
            "status",
            "closed",
            "closes_at",
            now.minusSeconds(30).toString(),
            "batch_closes_at",
            now.plusSeconds(300).toString(),
            "exam_score_release",
            "after_class",
            "exam_review_release",
            "after_batch");
    var released = ExamRelease.visibility(publication, true, now.toEpochMilli());
    assertTrue(released.scoreOpen());
    assertTrue(released.reviewOpen());
    assertEquals(now.minusSeconds(30).toEpochMilli(), released.reviewAt());
    publication.put("effective_closes_at", now.plusSeconds(30).toString());
    assertFalse(ExamRelease.visibility(publication, true, now.toEpochMilli()).reviewOpen());
  }

  @Test
  void manualScoresGateReviewAndNeverPolicyDoesNotHideTeacherResults() {
    var publication =
        fields(
            "mode",
            "exam",
            "status",
            "closed",
            "closes_at",
            now.minusSeconds(30).toString(),
            "exam_score_release",
            "manual",
            "exam_review_release",
            "after_batch");
    assertFalse(ExamRelease.visibility(publication, true, now.toEpochMilli()).reviewOpen());
    publication.put("exam_scores_released_at", now.toString());
    assertTrue(ExamRelease.visibility(publication, true, now.toEpochMilli()).reviewOpen());
    publication.put("exam_review_release", "never");
    assertTrue(ExamRelease.visibility(publication, true, now.toEpochMilli()).never());
    assertFalse(ExamRelease.visibility(publication, true, now.toEpochMilli()).reviewOpen());
    assertTrue(ExamRelease.visibility(publication, false, now.toEpochMilli()).reviewOpen());
  }

  @Test
  void manualReviewOnlyRequiresThisClassToFinishAndItsScoresToOpen() {
    var readiness =
        fields(
            "class_ended",
            0,
            "batch_ended",
            0,
            "scores_open",
            1,
            "other_classes_waiting",
            2,
            "effective_closes_at",
            now.plusSeconds(300).toString(),
            "batch_closes_at",
            now.plusSeconds(1800).toString());
    assertTrue(ExamRelease.manualReviewBlock(readiness).contains("本班考试尚未结束"));
    assertTrue(ExamRelease.manualReviewBlock(readiness).contains("11月28日 20:05"));
    readiness.put("class_ended", 1);
    assertEquals("", ExamRelease.manualReviewBlock(readiness));
    readiness.put("scores_open", 0);
    assertEquals("请先公布本班成绩，再开放答案与解析。", ExamRelease.manualReviewBlock(readiness));
  }
}
