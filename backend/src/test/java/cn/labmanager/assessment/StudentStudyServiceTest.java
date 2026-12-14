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

class StudentStudyServiceTest {
  private final Database database = mock(Database.class);
  private final AccessControl access = mock(AccessControl.class);
  private final AnswerWorkspaceService workspace = mock(AnswerWorkspaceService.class);
  private StudentStudyService study;
  private Map<String, Object> attempt;

  @BeforeEach
  void setup() throws Exception {
    var mapper = new ObjectMapper();
    var paper = new AnswerPaper(mapper);
    study = new StudentStudyService(database, access, paper, workspace);
    attempt =
        fields(
            "id",
            "51",
            "owner_id",
            "7",
            "paper_version",
            AnswerPaper.VERSION,
            "status",
            "in_progress",
            "mode",
            "practice",
            "deadline_at",
            null,
            "revision",
            2,
            "paper_snapshot",
            mapper.writeValueAsString(paper.questions()));
    when(access.user()).thenReturn(new CurrentUser(7, "student", "测试学生", "student", false));
    when(database.one(startsWith("SELECT * FROM account_answer_attempts"), eq(51L), eq(7L)))
        .thenReturn(attempt);
  }

  @Test
  void activeExamBlocksOpeningTheCollectionButNotStarringTheCurrentQuestion() {
    attempt.put("mode", "exam");
    when(database.count(startsWith("SELECT COUNT(*) FROM account_answer_attempts"), eq(7L)))
        .thenReturn(1L);
    assertThrows(BusinessException.class, () -> study.favorites(1, "", ""));
    assertEquals(Map.of("favorite", true), study.setFavorite(51, "file-copy", true));
    verify(database)
        .execute(startsWith("INSERT INTO student_question_favorites"), any(Object[].class));
    assertThrows(BusinessException.class, () -> study.setFavorite(51, "other", true));
  }

  @Test
  @SuppressWarnings("unchecked")
  void lockedExamFavoritesDoNotReturnQuestionContent() {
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
    when(database.list(startsWith("SELECT f.id"), any(Object[].class)))
        .thenReturn(
            List.of(
                fields(
                    "id",
                    "9",
                    "source_title",
                    "未开放的考试",
                    "viewable",
                    0,
                    "question_key",
                    "file-copy",
                    "prompt",
                    "不能泄露",
                    "source_attempt_id",
                    "51")));
    var result = (Map<String, Object>) study.favorites(1, "", "");
    var favorite = ((List<Map<String, Object>>) result.get("items")).get(0);
    assertFalse((Boolean) favorite.get("viewable"));
    assertNull(favorite.get("prompt"));
    assertNull(favorite.get("questionKey"));
    assertNull(favorite.get("attemptId"));
    assertEquals(Map.of("favorites", List.of(), "drafts", List.of()), study.attemptStudy(51));
    verify(database, never()).list(startsWith("SELECT question_key,content"), any(Object[].class));
  }

  @Test
  void bankQuestionIdentityDeduplicatesAcrossPapersButPreservesEachRevision() {
    assertEquals(
        StudentStudyService.identity("q96v2", attempt, Map.of("id", "20")),
        StudentStudyService.identity("q96v2", attempt, Map.of("id", "25")));
    assertNotEquals(
        StudentStudyService.identity("q96v2", attempt, Map.of("id", "20")),
        StudentStudyService.identity("q96v3", attempt, Map.of("id", "20")));
  }
}
