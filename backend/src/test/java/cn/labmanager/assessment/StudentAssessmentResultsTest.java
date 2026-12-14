package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StudentAssessmentResultsTest {
  private final Database database = mock(Database.class);
  private final AccessControl access = mock(AccessControl.class);
  private final AnswerPaper paper = mock(AnswerPaper.class);
  private final AssessmentRankingStore rankings = mock(AssessmentRankingStore.class);
  private final StudentAssessmentResults results =
      new StudentAssessmentResults(database, access, paper, rankings);

  @BeforeEach
  void authenticate() {
    when(access.user()).thenReturn(new CurrentUser(54, "student", "测试学生", "student", false));
  }

  private void selected(int visible) {
    when(database.one(startsWith("SELECT p.id publication_id"), eq(54L), eq(91L)))
        .thenReturn(
            fields(
                "publication_id",
                "27",
                "ranking_version",
                2L,
                "title",
                "测试练习",
                "mode",
                "practice",
                "purpose",
                "regular",
                "class_name",
                "示例班",
                "maximum_score",
                100,
                "total_score",
                70,
                "score_available",
                visible,
                "review_available",
                visible,
                "student_id",
                "12",
                "paper_snapshot",
                "snapshot"));
  }

  private void ranked() {
    when(rankings.read("27", 2L))
        .thenReturn(new AssessmentRankingStore.Snapshot(
            List.of(new PracticeClassRanking.Submission("12", 90, 51_000L),
                new PracticeClassRanking.Submission("13", 90, 55_000L)),
            List.of(new AssessmentRankingStore.RosterEntry("12", "学生甲"),
                new AssessmentRankingStore.RosterEntry("13", "学生乙"))));
  }

  @Test
  void lockedAnswersReturnNeitherRankingNorRecommendations() {
    selected(0);
    assertThrows(BusinessException.class, () -> results.compare(91));
    verify(database, never()).list(anyString(), any(Object[].class));
  }

  @Test
  void returnsOwnBestOnlyAndMeaningfulReviewSuggestions() {
    selected(1);
    ranked();
    when(paper.fromSnapshot("snapshot"))
        .thenReturn(
            List.of(
                question("question-1", "文件管理"),
                question("question-2", "文件管理"),
                question("question-3", "文件管理"),
                question("question-4", "图像编辑")));
    when(database.list(startsWith("SELECT question_key,is_correct"), eq(91L)))
        .thenReturn(
            List.of(
                fields("question_key", "question-1", "is_correct", 1),
                fields("question_key", "question-2", "is_correct", 0),
                fields("question_key", "question-3", "is_correct", 1),
                fields("question_key", "question-4", "is_correct", 0)));

    var comparison = results.compare(91);
    assertEquals(70, comparison.get("myScore"));
    assertEquals(
        Map.of(
            "position",
            1,
            "participants",
            2,
            "shared",
            false,
            "bestScore",
            90,
            "activeMilliseconds",
            51_000L),
        comparison.get("practiceRank"));
    assertEquals(
        List.of(Map.of("chapter", "文件管理", "correct", 2, "total", 3, "questionKey", "question-2")),
        comparison.get("reviewSuggestions"));
    assertNull(comparison.get("averageScore"));
    assertFalse(comparison.containsKey("students"));
  }

  @Test
  void activeExamOnlySuppressesReviewSuggestions() {
    selected(1);
    ranked();
    when(database.count(contains("mode='exam'"), eq(54L))).thenReturn(1L);
    var comparison = results.compare(91);
    assertNotNull(comparison.get("practiceRank"));
    assertEquals(List.of(), comparison.get("reviewSuggestions"));
    verifyNoInteractions(paper);
  }

  private static AnswerPaper.Question question(String id, String chapter) {
    return new AnswerPaper.Question(
        id, "single", "示例题", List.of(), null, "", null, 10, false, chapter, null);
  }
}
