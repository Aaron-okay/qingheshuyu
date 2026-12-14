package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AssessmentCloseReceiptTest {
  @Test
  void keepsTimedOutYetUnsettledAnswersOutOfTheMakeupRoster() {
    var now = Instant.parse("2026-12-01T12:00:00Z");
    var receipt = AssessmentCloseReceipt.fromRoster(5, now, List.of(
        fields("student_id", "21", "status", "submitted"),
        fields("student_id", "22", "status", "closed"),
        fields("student_id", "23", "status", "in_progress"),
        fields("student_id", "24", "status", "not_started")));
    assertEquals(new AssessmentCloseReceipt("5", now.toString(),
        new AssessmentCloseReceipt.Counts(1, 1, 1, 1), List.of("22", "24")), receipt);
  }

  @Test
  void acceptsAnEmptyRosterWithoutRecommendingMakeup() {
    var receipt = AssessmentCloseReceipt.fromRoster(5, Instant.EPOCH, List.of());
    assertEquals(new AssessmentCloseReceipt.Counts(0, 0, 0, 0), receipt.counts());
    assertEquals(List.of(), receipt.unsubmittedStudentIds());
  }
}
