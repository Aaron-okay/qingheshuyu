package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class StudentNoteServiceTest {
  private final Database database = mock(Database.class);
  private final AccessControl access = mock(AccessControl.class);
  private final AnswerWorkspaceService workspace = mock(AnswerWorkspaceService.class);
  private StudentNoteService notes;
  private Map<String, Object> attempt;

  @BeforeEach
  void setup() throws Exception {
    var mapper = new ObjectMapper();
    var paper = new AnswerPaper(mapper);
    var study = new StudentStudyService(database, access, paper, workspace);
    notes = new StudentNoteService(database, access, paper, workspace, study);
    attempt =
        fields(
            "id",
            "51",
            "status",
            "submitted",
            "paper_snapshot",
            mapper.writeValueAsString(paper.questions()));
    when(access.user()).thenReturn(new CurrentUser(7, "student", "测试学生", "student", false));
    when(workspace.publication(attempt)).thenReturn(null);
    when(database.one(startsWith("SELECT * FROM account_answer_attempts"), eq(51L), eq(7L)))
        .thenReturn(attempt);
  }

  @Test
  void inProgressOrUnreleasedAttemptsCannotReadOrCreateNotes() {
    attempt.put("status", "in_progress");
    assertThrows(BusinessException.class, () -> notes.forAttempt(51));
    attempt.put("status", "submitted");
    when(workspace.publication(attempt))
        .thenReturn(
            fields(
                "mode",
                "exam",
                "closes_at",
                "2100-01-01T00:00:00Z",
                "exam_score_release",
                "on_submit",
                "exam_review_release",
                "never"));
    assertThrows(BusinessException.class, () -> notes.save(51, "file-copy", "私密", 0));
    verify(database, never()).execute(anyString(), any(Object[].class));
  }

  @Test
  void aRunningExamBlocksNotesEvenWhenTheSourceReviewIsOpen() {
    when(database.count(startsWith("SELECT COUNT(*) FROM account_answer_attempts"), eq(7L)))
        .thenReturn(1L);
    assertThrows(BusinessException.class, () -> notes.forAttempt(51));
    assertThrows(BusinessException.class, () -> notes.list(1, ""));
    assertThrows(BusinessException.class, () -> notes.save(51, "file-copy", "笔记", 0));
    verify(database, never()).execute(anyString(), any(Object[].class));
  }

  @Test
  void createsOnlyForTheAuthorizedAttemptAndRejectsOutdatedEdits() {
    var saved = Map.<String, Object>of("id", "2", "content", "复习笔记", "revision", 1);
    when(database.one(
            startsWith("SELECT id,question_key,content"), eq(51L), eq(7L), eq("file-copy")))
        .thenReturn(saved);
    assertEquals(saved, notes.save(51, "file-copy", " 复习笔记 ", 0));
    verify(database).execute(startsWith("INSERT INTO student_question_notes"), any(Object[].class));
    when(database.list(startsWith("SELECT id,revision"), eq(51L), eq(7L), eq("file-copy")))
        .thenReturn(List.of(saved));
    assertThrows(BusinessException.class, () -> notes.save(51, "file-copy", "冲突", 0));
    assertThrows(BusinessException.class, () -> notes.save(51, "outside", "未知题目", 0));
    when(database.one(startsWith("SELECT * FROM account_answer_attempts"), eq(72L), eq(7L)))
        .thenThrow(new BusinessException(HttpStatus.NOT_FOUND, "不存在"));
    assertThrows(BusinessException.class, () -> notes.forAttempt(72));
    verify(database, never())
        .execute(startsWith("UPDATE student_question_notes"), any(Object[].class));
  }
}
