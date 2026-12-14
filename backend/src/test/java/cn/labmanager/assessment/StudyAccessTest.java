package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

class StudyAccessTest {
  final Database db = mock(Database.class);
  final AccessControl access = mock(AccessControl.class);
  final StudyAccessController controller = new StudyAccessController(db, access);

  @Test
  void examEditsAndRevisionsShareAnIdentity() {
    assertEquals("42", StudyAccessController.bankId("q42v3"));
    assertEquals("42", StudyAccessController.bankId("q42v4eaaabc"));
    assertNull(StudyAccessController.bankId("sample"));
  }

  @Test
  void pendingExamPreventsGrant() {
    when(access.user()).thenReturn(new CurrentUser(1, "teacher", "教师", "teacher", false));
    when(db.list(contains("assessment_paper_drafts"))).thenReturn(List.of(Map.of("ids", "ids")));
    when(db.parse("ids")).thenReturn(List.of("q42v1"));
    assertThrows(
        BusinessException.class,
        () ->
            controller.grant(
                new StudyAccessController.Grant(
                    List.of(2L),
                    List.of(new StudyAccessController.Item(42, 3)),
                    null,
                    Instant.now().plusSeconds(600))));
    verify(access).classAccess(2);
    verify(db, never()).execute(anyString(), any(Object[].class));
  }

  @Test
  void expiredWindowRejectsBeforeWrite() {
    assertThrows(
        BusinessException.class,
        () ->
            controller.grant(
                new StudyAccessController.Grant(
                    List.of(2L),
                    List.of(new StudyAccessController.Item(42, 3)),
                    null,
                    Instant.EPOCH)));
    verifyNoInteractions(db);
  }

  @Test
  void recommendMistakesThenUnseenWeakTopics() {
    assertEquals(0, SmartPracticeController.priority(false, false));
    assertEquals(1, SmartPracticeController.priority(null, true));
    assertEquals(2, SmartPracticeController.priority(null, false));
    assertEquals(3, SmartPracticeController.priority(true, false));
  }

  @Test
  void noFallbackToDifferentDifficulty() {
    var plan =
        new SmartPaperQuota.Plan(1, 10, List.of(new SmartPaperQuota.Rule("", "single", 1, 10, 5)));
    var easy = new SmartPaperQuota.Candidate("A", "基础", "single", 1, 10);
    var hard = new SmartPaperQuota.Candidate("B", "综合", "single", 5, 10);
    assertThrows(
        BusinessException.class,
        () -> SmartPaperQuota.assign(plan, List.of(easy), new Random(11), false));
    assertEquals(
        Map.of("B", 10), SmartPaperQuota.assign(plan, List.of(easy, hard), new Random(12), false));
  }
}
