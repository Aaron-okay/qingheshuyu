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
import org.junit.jupiter.api.Test;

class AssessmentLeaderboardServiceTest {
  private final Database database = mock(Database.class);
  private final AccessControl access = mock(AccessControl.class);
  private final AssessmentRankingStore rankings = mock(AssessmentRankingStore.class);
  private final AssessmentLeaderboardService service =
      new AssessmentLeaderboardService(database, access, rankings, mock(AssessmentLiveUpdates.class));

  @Test
  void closedOrUnsubmittedScoreDoesNotLoadPeerDetails() {
    when(access.user()).thenReturn(new CurrentUser(7, "student", "测试同学", "student", false));
    when(database.one(contains("CASE WHEN"), eq(91L), eq(7L))).thenReturn(Map.of("visible", 0));
    assertThrows(BusinessException.class, () -> service.read(91));
    verifyNoInteractions(rankings);
    verify(database, never()).list(anyString(), any(Object[].class));
  }

  @Test
  void publishedScoreReturnsOnlyRosterScoresAndRelevantTimeDelta() {
    when(access.user()).thenReturn(new CurrentUser(7, "student", "测试同学", "student", false));
    when(database.one(contains("CASE WHEN"), eq(91L), eq(7L)))
        .thenReturn(
            fields(
                "visible",
                1,
                "student_id",
                "12",
                "title",
                "本次考试",
                "class_name",
                "本班",
                "ranking_version",
                4L,
                "maximum_score",
                100));
    when(rankings.read(91L, 4L))
        .thenReturn(new AssessmentRankingStore.Snapshot(
            List.of(
                new PracticeClassRanking.Submission("12", 90, 1400L),
                new PracticeClassRanking.Submission("19", 90, 2100L)),
            List.of(new AssessmentRankingStore.RosterEntry("12", "测试学生甲"),
                new AssessmentRankingStore.RosterEntry("19", "测试学生乙"))));
    var result = service.read(91);
    assertEquals(
        List.of(
            Map.of(
                "key",
                "r1",
                "name",
                "测试学生甲",
                "position",
                1,
                "score",
                90,
                "shared",
                false,
                "mine",
                true),
            Map.of(
                "key",
                "r2",
                "name",
                "测试学生乙",
                "position",
                2,
                "score",
                90,
                "shared",
                false,
                "mine",
                false)),
        result.get("rows"));
    assertEquals(
        List.of(Map.of("key", "r2", "relation", "after", "points", 0, "timeDelta", 700L)),
        result.get("rivals"));
  }

  @Test
  void teacherMayEnableAnExamButNotAnAnswerOnlyPractice() {
    when(database.one(startsWith("SELECT class_id"), eq(91L)))
        .thenReturn(
            fields("class_id", "42", "mode", "exam", "purpose", "regular"),
            fields(
                "class_id",
                "42",
                "mode",
                "practice",
                "purpose",
                "regular",
                "practice_feedback",
                "answer_only"));
    service.configure(91L, Map.of("enabled", true));
    verify(access).classAccess(42L);
    verify(database).execute(startsWith("UPDATE assessment_publications"), eq(true), eq(91L));
    assertThrows(BusinessException.class, () -> service.configure(91L, Map.of("enabled", true)));
  }
}
