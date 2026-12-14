package cn.labmanager.assessment;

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

class AssessmentBankManagementTest {
  private final Database database = mock(Database.class);
  private final AccessControl access = mock(AccessControl.class);
  private final AssessmentBankService service =
      new AssessmentBankService(database, access, new ObjectMapper(), null);

  @BeforeEach
  void teacherScope() {
    when(access.user()).thenReturn(new CurrentUser(17, "teacher", "测试教师", "teacher", false));
  }

  @Test
  void renameUpdatesOnlyActiveQuestionsInTheCurrentTeachersScope() {
    when(database.list(contains("owner_id=17 AND course_id IS NULL"), eq("新题库"), eq("原题库"), eq("新题库")))
        .thenReturn(List.of(chapterRow("1", false), chapterRow("2", false), chapterRow("3", false)));
    when(database.execute(contains("SET chapter=?,revision=revision+1"), eq("新题库"), eq("原题库")))
        .thenReturn(3);

    assertEquals(
        Map.of("name", "新题库", "count", 3, "merged", false, "totalCount", 3L),
        service.renameChapter(Map.of("chapter", "原题库", "newName", " 新题库 ", "count", 3)));
    verify(database).execute(contains("status='active' AND owner_id=17"), eq("新题库"), eq("原题库"));
    verify(access).audit("rename_question_chapter", "assessment_question", 0);
  }

  @Test
  void duplicateNameAndChangedChapterAreRejectedWithoutAudit() {
    when(database.list(contains("ORDER BY id FOR UPDATE"), eq("目标题库"), eq("原题库"), eq("目标题库")))
        .thenReturn(List.of(chapterRow("1", false), chapterRow("3", true)));
    assertEquals(
        HttpStatus.CONFLICT,
        assertThrows(
                BusinessException.class,
                () ->
                    service.renameChapter(Map.of("chapter", "原题库", "newName", "目标题库", "count", 1)))
            .getStatus());
    verify(database, never()).execute(anyString(), any(Object[].class));

    when(database.execute(contains("BINARY TRIM(chapter)"), eq("原题库"))).thenReturn(2);
    assertEquals(
        HttpStatus.CONFLICT,
        assertThrows(
                BusinessException.class,
                () -> service.archiveChapter(Map.of("chapter", "原题库", "count", 1)))
            .getStatus());
    verify(access, never()).audit(anyString(), anyString(), anyLong());
  }

  @Test
  void mergesOnlyTheSourceWhenTheTargetCountWasConfirmed() {
    when(database.list(contains("owner_id=17 AND course_id=7"), eq("目标题库"), eq("原题库"), eq("目标题库")))
        .thenReturn(List.of(chapterRow("1", false), chapterRow("2", true), chapterRow("3", true)));
    var request = Map.<String, Object>of(
        "chapter", "原题库", "newName", "目标题库", "count", 1, "courseId", "7", "mergeTargetCount", 2);
    when(database.execute(contains("owner_id=17 AND course_id=7 AND BINARY TRIM(chapter)"), eq("目标题库"), eq("原题库")))
        .thenReturn(1);
    assertEquals(Map.of("name", "目标题库", "count", 1, "merged", true, "totalCount", 3L), service.renameChapter(request));
    verify(database).execute(contains("SET chapter=?,revision=revision+1"), eq("目标题库"), eq("原题库"));
    verify(access).audit("merge_question_chapter", "assessment_question", 0);
  }

  @Test
  void aStaleMergeConfirmationCannotTurnIntoAnUnconfirmedMove() {
    when(database.list(contains("ORDER BY id FOR UPDATE"), eq("目标题库"), eq("原题库"), eq("目标题库")))
        .thenReturn(List.of(chapterRow("1", false)));
    var request = Map.<String, Object>of(
        "chapter", "原题库", "newName", "目标题库", "count", 1, "mergeTargetCount", 1);
    assertEquals(HttpStatus.CONFLICT, assertThrows(BusinessException.class, () -> service.renameChapter(request)).getStatus());
    verify(database, never()).execute(anyString(), any(Object[].class));
    verify(access, never()).audit(anyString(), anyString(), anyLong());
  }

  private static Map<String, Object> chapterRow(String id, boolean mergeTarget) {
    return Map.of("id", id, "is_merge_target", mergeTarget ? 1 : 0);
  }

  @Test
  void archivesOnlySelectedQuestionsOnceEveryRevisionMatches() {
    var request =
        Map.<String, Object>of(
            "items", List.of(Map.of("id", "8", "revision", 4), Map.of("id", "3", "revision", 2)));
    when(database.list(
            contains("owner_id=17 AND id IN (?,?) ORDER BY id FOR UPDATE"), eq(3L), eq(8L)))
        .thenReturn(List.of(Map.of("id", "3", "revision", 2), Map.of("id", "8", "revision", 4)));
    when(database.execute(contains("status='archived'"), eq(3L), eq(8L))).thenReturn(2);

    assertEquals(Map.of("count", 2), service.archiveBatch(request));
    verify(access).audit("archive_question_batch", "assessment_question", 0);
  }

  @Test
  void staleOrUnauthorizedRowPreventsTheWholeBatch() {
    var request = Map.<String, Object>of("items", List.of(Map.of("id", "8", "revision", 4)));
    when(database.list(contains("owner_id=17 AND id IN (?)"), eq(8L)))
        .thenReturn(List.of(Map.of("id", "8", "revision", 5)), List.of());
    for (int attempt = 0; attempt < 2; attempt++) {
      assertEquals(
          HttpStatus.CONFLICT,
          assertThrows(BusinessException.class, () -> service.archiveBatch(request)).getStatus());
    }
    verify(database, never()).execute(anyString(), any(Object[].class));
  }
}
