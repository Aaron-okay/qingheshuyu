package cn.labmanager.schedule;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.lesson.LessonService;
import cn.labmanager.lesson.VenueService;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import java.util.*;
import org.junit.jupiter.api.Test;

class SchedulePreviewTest {
  final Database db = mock(Database.class);
  final AccessControl access = mock(AccessControl.class);
  final LessonService lessons = mock(LessonService.class);
  final ScheduleService service =
      new ScheduleService(db, access, lessons, mock(VenueService.class));
  final Map<String, Object> row =
      Map.of(
          "teacher_id",
          "7",
          "class_id",
          "2",
          "course_id",
          "3",
          "status",
          "scheduled",
          "version",
          1,
          "scheduled_at",
          "2099-01-01T00:00:00Z");
  final Map<String, Object> change =
      Map.of(
          "lessonId",
          "6",
          "version",
          1,
          "reason",
          "调整日期",
          "type",
          "move",
          "periodId",
          "2",
          "roomId",
          "3",
          "date",
          "2099-01-03",
          "idempotencyKey",
          "preview-key");

  SchedulePreviewTest() {
    when(access.user()).thenReturn(new CurrentUser(7, "demo", "demo", "teacher", false));
    when(lessons.accessible(eq(6L), anyBoolean())).thenReturn(row);
    when(db.one(anyString(), any(Object[].class)))
        .thenAnswer(
            inv -> {
              String sql = inv.getArgument(0);
              if (sql.contains("FROM terms"))
                return Map.of("id", "1", "starts_on", "2099-01-01", "ends_on", "2099-06-01");
              if (sql.contains("FROM time_periods"))
                return Map.of("id", "2", "starts_at", "08:00:00", "ends_at", "08:45:00");
              return Map.of("term_id", "1", "kind", "lab");
            });
  }

  @Test
  void weekendPreviewDoesNotChangeLessons() {
    service.adjustSet(List.of(change), true);
    verify(db, never()).execute(startsWith("UPDATE lesson_sessions"), any(Object[].class));
    verify(db, never()).insert(anyString(), anyMap());
    verify(access, never()).audit(anyString(), anyString(), anyLong());
  }

  @Test
  void rejectsStaleDuplicateAndUnauthorized() {
    var stale = new HashMap<>(change);
    stale.put("version", 2);
    assertThrows(BusinessException.class, () -> service.adjustSet(List.of(stale), true));
    assertThrows(BusinessException.class, () -> service.adjustSet(List.of(change, change), true));
    when(access.user()).thenReturn(new CurrentUser(8, "other", "other", "teacher", false));
    assertThrows(BusinessException.class, () -> service.adjustSet(List.of(change), false));
    assertThrows(BusinessException.class, () -> service.history(6));
  }

  @Test
  void collisionStopsPreviewAndCommit() {
    when(db.list(startsWith("SELECT class_id,teacher_id"), any(Object[].class)))
        .thenReturn(List.of(Map.of("teacher_id", "7", "class_id", "9")));
    for (boolean preview : List.of(true, false)) {
      var ex =
          assertThrows(BusinessException.class, () -> service.adjustSet(List.of(change), preview));
      assertTrue(ex.getMessage().contains("本教师已有课次"));
    }
    verify(db, never()).insert(anyString(), anyMap());
  }

  @Test
  void suggestsOnlyAnAvailablePeriodOnTheConflictingDay() {
    when(db.list(startsWith("SELECT class_id,teacher_id"), any(Object[].class)))
        .thenReturn(List.of(Map.of("teacher_id", "7", "class_id", "9")))
        .thenReturn(List.of());
    when(db.list(startsWith("SELECT label,starts_at"), any(Object[].class)))
        .thenReturn(
            List.of(Map.of("label", "第二节", "starts_at", "09:00:00", "ends_at", "09:45:00")));
    var error =
        assertThrows(BusinessException.class, () -> service.adjustSet(List.of(change), true));
    assertTrue(error.getMessage().contains("第二节"));
    verify(db, never()).insert(anyString(), anyMap());
  }
}
