package cn.labmanager.schedule;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.lesson.*;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class AdminPlanningTest {
  final Database db = mock(Database.class);
  final AccessControl access = mock(AccessControl.class);
  final LessonService lessons = mock(LessonService.class);
  final ScheduleService service =
      new ScheduleService(db, access, lessons, mock(VenueService.class));
  Map<String, Object> row =
      Map.of(
          "classCode",
          "1",
          "courseCode",
          "2",
          "roomCode",
          "3",
          "startWeek",
          1,
          "endWeek",
          1,
          "weekday",
          1,
          "periodNo",
          1,
          "teacherUsername",
          "demo");

  AdminPlanningTest() {
    when(access.user()).thenReturn(new CurrentUser(7, "principal", "校管", "admin", false));
    when(db.one(anyString(), any(Object[].class)))
        .thenAnswer(
            inv -> {
              String sql = inv.getArgument(0);
              if (sql.contains("FROM terms"))
                return Map.of(
                    "id",
                    "1",
                    "starts_on",
                    "2099-01-05",
                    "ends_on",
                    "2099-06-01",
                    "first_week_monday",
                    "2099-01-05");
              if (sql.contains("FROM time_periods"))
                return Map.of("id", "2", "starts_at", "08:00:00", "ends_at", "08:45:00");
              return Map.of("term_id", "1", "kind", "lab");
            });
    when(db.json(any())).thenReturn("demo");
    when(db.list(startsWith("SELECT version,value"), any(Object[].class)))
        .thenReturn(List.of(Map.of("value", "draft", "version", 3)));
    when(db.parse("draft")).thenReturn(List.of(row));
    when(db.list(startsWith("SELECT id FROM "), any(Object[].class)))
        .thenReturn(List.of(Map.of("id", "2")));
  }

  @Test
  void validatesAssignmentAndRejectsStaleDraft() {
    var stale =
        assertThrows(
            BusinessException.class,
            () -> service.plan(1, Map.of("action", "preview", "version", 2)));
    assertTrue(stale.getMessage().contains("草稿"));
    var denied =
        assertThrows(
            BusinessException.class,
            () -> service.plan(1, Map.of("action", "preview", "version", 3)));
    assertTrue(denied.getMessage().contains("任课教师"), denied.getMessage());
    verify(db, never()).insert(eq("lesson_sessions"), anyMap());
  }

  @Test
  void publishesWithoutReplacingAndAttributesTeacherAndOperatorSeparately() {
    when(db.list(startsWith("SELECT u.id FROM users"), any(Object[].class)))
        .thenReturn(List.of(Map.of("id", "32")));
    service.plan(
        1,
        Map.of("action", "publish", "version", 3, "confirmation", ScheduleService.digest("demo")));
    verify(db)
        .insert(
            eq("lesson_sessions"),
            argThat(
                m ->
                    Long.valueOf(32).equals(m.get("teacher_id"))
                        && Long.valueOf(7).equals(m.get("created_by"))));
    verify(db, never()).execute(startsWith("UPDATE lesson_sessions"), any(Object[].class));
  }

  @Test
  void centralModeBlocksTeacherEntryAndImport() {
    when(access.user()).thenReturn(new CurrentUser(8, "demo", "教师", "teacher", false));
    when(db.list(startsWith("SELECT value FROM system_settings"), any(Object[].class)))
        .thenReturn(List.of(Map.of("value", "policy")));
    when(db.parse("policy")).thenReturn("central");
    Map<String, Object> body = Map.of("termId", 1, "idempotencyKey", "test");
    assertThrows(BusinessException.class, () -> service.addEntry(body));
    assertThrows(BusinessException.class, () -> service.importTimetable(body));
    verify(db, never()).insert(anyString(), anyMap());
    assertEquals(Map.of("mode", "central"), service.planning(1));
  }

  @Test
  void adminRoleRequiredForDraftAndSwap() {
    doThrow(new BusinessException("禁止")).when(access).administrator();
    assertThrows(BusinessException.class, () -> service.plan(1, Map.of("action", "save")));
    assertThrows(BusinessException.class, () -> service.swap(1, Map.of()));
    verifyNoInteractions(db);
  }
}
