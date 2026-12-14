package cn.labmanager.assessment;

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
import org.springframework.http.HttpStatus;

class AssessmentDisplayControllerTest {
  @Test
  void fullMarksRequiresTheEntireScoreEvenWhenTheTaskUsesACustomTopBand() {
    var entries = List.of(
        new AssessmentDisplayController.Entry("r1", "甲", 1, 90, false),
        new AssessmentDisplayController.Entry("r2", "乙", 2, 89, false),
        new AssessmentDisplayController.Entry("r3", "丙", 3, 72, false),
        new AssessmentDisplayController.Entry("r4", "丁", 4, 54, false),
        new AssessmentDisplayController.Entry("r5", "戊", 5, 53, false));
    var bands = AssessmentDisplayController.summarize(entries, 90, new GradeThresholds(60, 80, 95));
    assertEquals(new AssessmentDisplayController.Grades(1, 1, 2, 1, 60, 80), bands);
  }

  @Test
  void aDisplayGrantCannotBeUsedForAnotherPublicationAndIsRevocable() {
    var database = mock(Database.class);
    var access = mock(AccessControl.class);
    var controller = new AssessmentDisplayController(database, access, mock(AssessmentRankingStore.class));
    when(database.one(anyString(), eq(12L))).thenReturn(Map.of("class_id", 7L));
    when(access.user()).thenReturn(new CurrentUser(2L, "teacher", "教师", "teacher", false, false));
    var primary = controller.open(12).getBody();
    assertNotNull(primary);

    var replaced = controller.open(12).getBody();
    assertNotNull(replaced);
    assertNotEquals(primary.token(), replaced.token());
    assertThrows(BusinessException.class, () -> controller.display(12, primary.token()));
    assertThrows(BusinessException.class, () -> controller.display(13, replaced.token()));

    controller.close(12);
    assertEquals(HttpStatus.NOT_FOUND,
        assertThrows(BusinessException.class, () -> controller.display(12, replaced.token())).getStatus());
    verify(access, times(3)).classAccess(7L);
  }
}
