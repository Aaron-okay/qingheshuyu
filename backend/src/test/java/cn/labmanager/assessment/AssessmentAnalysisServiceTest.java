package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class AssessmentAnalysisServiceTest {
  @Test
  void joinsSelectedResultsByQuestionAndOptionIdAndKeepsUnsubmittedStudentsSeparate()
      throws Exception {
    var mapper = new ObjectMapper();
    var paper = new AnswerPaper(mapper);
    var choice = paper.questions().get(0);
    var ordering =
        paper.questions().stream()
            .filter(item -> item.type().equals("ordering"))
            .findFirst()
            .orElseThrow();
    var database = mock(Database.class);
    var access = mock(AccessControl.class);
    when(database.one(contains("SELECT publication.class_id"), eq(10L)))
        .thenReturn(
            fields(
                "class_id",
                "2",
                "title",
                "文件管理",
                "class_name",
                "一班",
                "maximum_score",
                20,
                "mode",
                "practice",
                "paper_snapshot",
                mapper.writeValueAsString(List.of(choice, ordering))));
    when(database.list(contains("SELECT roster.student_id"), eq(10L), eq(10L)))
        .thenReturn(
            List.of(
                participant("1", "in_progress", "10", 20),
                participant("2", "submitted", "11", 0),
                participant("3", "in_progress", null, null),
                participant("4", null, null, null),
                participant("5", "closed", null, null)));
    String distractor =
        choice.options().stream()
            .map(AnswerPaper.Option::id)
            .filter(optionId -> !optionId.equals(choice.correct().asText()))
            .findFirst()
            .orElseThrow();
    when(database.list(contains("SELECT response.attempt_id"), eq(10L)))
        .thenReturn(
            List.of(
                fields(
                    "attempt_id",
                    "10",
                    "question_key",
                    choice.id(),
                    "response",
                    choice.correct().toString()),
                fields(
                    "attempt_id",
                    "10",
                    "question_key",
                    ordering.id(),
                    "response",
                    ordering.correct().toString()),
                fields(
                    "attempt_id",
                    "11",
                    "question_key",
                    choice.id(),
                    "response",
                    mapper.writeValueAsString(distractor))));

    var service = new AssessmentAnalysisService(database, access, paper);
    var report = service.report(10L, null);
    verify(access).classAccess(2L);
    assertEquals("11", report.students().get(0).outcomes());
    assertEquals("0-", report.students().get(1).outcomes());
    assertTrue(report.students().subList(2,5).stream().allMatch(s -> s.outcomes().isEmpty()));
    assertEquals("first", report.attemptBasis());
    assertEquals(2, report.submitted());
    assertEquals(1, report.inProgress());
    assertEquals(1, report.notStarted());
    assertEquals(1, report.closedWithoutSubmission());
    assertEquals("closed", report.students().get(4).status());
    assertEquals(10.0, report.averageScore());
    assertEquals("10", report.students().get(0).attemptId());
    assertEquals(
        List.of(1, 0, 0, 0, 1),
        report.scoreBands().stream().map(AssessmentAnalysisService.ScoreBand::count).toList());
    var choiceCounts = report.questionCounts().get(0);
    assertEquals(1, choiceCounts.correct());
    assertEquals(1, choiceCounts.wrong());
    for (int index = 0; index < choice.options().size(); index++) {
      String id = choice.options().get(index).id();
      assertEquals(
          id.equals(choice.correct().asText()) || id.equals(distractor) ? 1 : 0,
          choiceCounts.optionCounts().get(index));
    }
    assertEquals(1, report.questionCounts().get(1).unanswered());
    assertTrue(report.questionCounts().get(1).optionCounts().isEmpty());
    assertEquals(1, report.scoreBands().get(0).questions().get(0).wrong());
    assertNull(report.students().get(2).attemptId());
    assertEquals("latest", service.report(10L, "latest").attemptBasis());
    verify(database).list(contains("submitted.id ASC"), eq(10L), eq(10L));
    verify(database).list(contains("submitted.id DESC"), eq(10L), eq(10L));
    when(database.one(contains("SELECT publication.class_id"), eq(10L)))
        .thenReturn(fields("class_id", "2", "title", "文件管理", "class_name", "一班",
            "maximum_score", 20, "mode", "exam", "paper_snapshot",
            mapper.writeValueAsString(List.of(choice, ordering))));
    assertEquals("latest", service.report(10L, "first").attemptBasis());
  }

  private static java.util.Map<String, Object> participant(
      String studentId, String lastStatus, String submittedAttempt, Integer score) {
    return fields(
        "student_id",
        studentId,
        "name_snapshot",
        "学生 " + studentId,
        "student_no_snapshot",
        "0" + studentId,
        "last_status",
        lastStatus,
        "submitted_id",
        submittedAttempt,
        "total_score",
        score);
  }
}
