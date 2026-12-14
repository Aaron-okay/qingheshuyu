package cn.labmanager.assessment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

record AssessmentCloseReceipt(
    String publicationId, String countedAt, Counts counts, List<String> unsubmittedStudentIds) {
  record Counts(int submitted, int unsubmitted, int notStarted, int settling) {}

  static AssessmentCloseReceipt fromRoster(
      long publicationId, Instant countedAt, List<Map<String, Object>> roster) {
    int submitted = 0, unsubmitted = 0, notStarted = 0, settling = 0;
    var missing = new ArrayList<String>();
    for (var student : roster) {
      switch (student.get("status").toString()) {
        case "submitted" -> submitted++;
        case "in_progress" -> settling++;
        case "closed" -> {
          unsubmitted++;
          missing.add(student.get("student_id").toString());
        }
        case "not_started" -> {
          notStarted++;
          missing.add(student.get("student_id").toString());
        }
        default -> throw new IllegalStateException("未知的收卷状态");
      }
    }
    return new AssessmentCloseReceipt(Long.toString(publicationId), countedAt.toString(),
        new Counts(submitted, unsubmitted, notStarted, settling), List.copyOf(missing));
  }
}
