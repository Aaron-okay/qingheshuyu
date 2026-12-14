package cn.labmanager.lesson;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LiveClassControllerTest {
  final Database db = mock(Database.class);
  final AccessControl access = mock(AccessControl.class);
  final LessonService lessons = mock(LessonService.class);
  final LiveClassController ctrl = new LiveClassController(db, access, lessons);

  @Test
  void rolesAreSeparate() {
    assertThrows(
        BusinessException.class,
        () -> ctrl.update(new LiveClassController.Change(1, 0, "accept"), false));
    assertThrows(
        BusinessException.class,
        () -> ctrl.update(new LiveClassController.Change(1, 0, "raise"), true));
    verifyNoInteractions(db);
  }

  @Test
  void cannotOverwriteNewRequest() {
    var error =
        assertThrows(
            BusinessException.class,
            () -> ctrl.update(new LiveClassController.Change(1, 2, "resolve"), true));
    assertEquals(409, error.getStatus().value());
    verify(db).execute(contains("revision=? AND raised_at IS NOT NULL"), eq(1L), eq(2L));
  }

  @Test
  void mustBeTeachingThisLesson() {
    when(lessons.accessible(1, false))
        .thenReturn(Map.of("teacher_id", "2", "status", "in_progress"));
    when(access.user()).thenReturn(new CurrentUser(3, "teacher", "教师", "teacher", false));
    assertEquals(
        403, assertThrows(BusinessException.class, () -> ctrl.live(1)).getStatus().value());
    verifyNoInteractions(db);
  }

  @Test
  void cannotSignalForPeer() {
    when(access.user()).thenReturn(new CurrentUser(3, "student", "学生", "student", false));
    when(db.list(contains("FROM users"), eq(3L))).thenReturn(List.of(Map.of("id", "9")));
    assertThrows(
        BusinessException.class, () -> ctrl.student(new LiveClassController.Change(8, 0, "raise")));
    verify(db, never()).execute(anyString(), any(Object[].class));
  }
}
