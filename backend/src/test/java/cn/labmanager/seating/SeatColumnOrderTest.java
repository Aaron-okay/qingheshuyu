package cn.labmanager.seating;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

class SeatColumnOrderTest {
    @Test
    void ordersUnevenColumnsByPositionAndIncludesDisabledPhysicalSeats() {
        var seats =
                List.of(
                        seat("4", 240, 100, 1),
                        seat("2", 103, 200, 0),
                        seat("3", 98, 300, 1),
                        seat("1", 100, 100, 1),
                        Map.<String, Object>of("kind", "desk", "x", 96, "y", 20, "width", 100));
        assertEquals(
                List.of("1", "2", "3", "4"),
                SeatColumnOrder.sort(seats).stream().map(seat -> seat.get("id")).toList());
        assertEquals("4", seats.get(0).get("id"));
    }

    @Test
    void columnToleranceDoesNotAccumulateAcrossOffsetSeats() {
        var seats = List.of(seat("3", 118, 50, 1), seat("2", 109, 100, 1), seat("1", 100, 200, 1));
        assertEquals(
                List.of("2", "1", "3"),
                SeatColumnOrder.sort(seats).stream().map(seat -> seat.get("id")).toList());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void orderedPlanAssignsRosterDownColumnsAndSkipsUnavailableSeats() {
        Database database = mock(Database.class);
        AccessControl access = mock(AccessControl.class);
        when(access.user()).thenReturn(new CurrentUser(1, "admin", "管理员", "admin", true));
        when(database.list(contains("layout_items"), anyLong()))
                .thenReturn(
                        List.of(
                                seat("1", 100, 100, 1),
                                seat("4", 240, 100, 1),
                                seat("2", 100, 200, 0),
                                seat("5", 240, 200, 1),
                                seat("3", 100, 300, 1)));
        when(database.list(contains("class_enrollments"), anyLong()))
                .thenReturn(List.of(Map.of("id", "101"), Map.of("id", "102"), Map.of("id", "103")));
        when(database.insert(eq("seating_plans"), anyMap())).thenReturn(20L);
        when(database.count(contains("MAX(latest.version)"), anyLong())).thenReturn(1L);
        LayoutService service = new LayoutService(database, access, new LayoutTemplateService());
        assertEquals(20L, service.savePlan(1, Map.of("layoutId", "10", "mode", "ordered")));
        ArgumentCaptor<Map<String, Object>> assignments =
                ArgumentCaptor.forClass((Class) Map.class);
        verify(database, times(3)).insert(eq("seating_assignments"), assignments.capture());
        assertEquals(
                List.of(1L, 3L, 4L),
                assignments.getAllValues().stream()
                        .map(assignment -> assignment.get("layout_item_id"))
                        .toList());
        assertEquals(
                List.of(101L, 102L, 103L),
                assignments.getAllValues().stream()
                        .map(assignment -> assignment.get("student_id"))
                        .toList());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void orderedPlanUsesNumericClassNumbersBeforeContinuingToTheNextColumn() {
        Database database = mock(Database.class);
        AccessControl access = mock(AccessControl.class);
        when(access.user()).thenReturn(new CurrentUser(1, "admin", "管理员", "admin", true));
        List<Map<String, Object>> seats = new ArrayList<>();
        Map<Long, String> labels = new LinkedHashMap<>();
        for (int row = 0; row < 7; row++) {
            for (int column = 0; column < 2; column++) {
                long seatId = column * 7L + row + 1;
                seats.add(seat(Long.toString(seatId), 100 + column * 140, 100 + row * 90, 1));
                labels.put(seatId, (column + 1) + "-" + (row + 1));
            }
        }
        List<Map<String, Object>> students = new ArrayList<>();
        for (int classNumber : List.of(14, 2, 10, 1, 9, 8, 3, 13, 4, 12, 5, 11, 6, 7))
            students.add(
                    Map.of(
                            "id",
                            Long.toString(100L + classNumber),
                            "class_number",
                            Integer.toString(classNumber),
                            "student_no",
                            Integer.toString(100000 + classNumber)));
        var originalRoster = List.copyOf(students);
        when(database.list(contains("layout_items"), anyLong())).thenReturn(seats);
        when(database.list(contains("class_enrollments"), anyLong())).thenReturn(students);
        when(database.insert(eq("seating_plans"), anyMap())).thenReturn(20L);
        when(database.count(contains("MAX(latest.version)"), anyLong())).thenReturn(1L);
        LayoutService service = new LayoutService(database, access, new LayoutTemplateService());

        assertEquals(20L, service.savePlan(1, Map.of("layoutId", "10", "mode", "ordered")));

        ArgumentCaptor<Map<String, Object>> assignments =
                ArgumentCaptor.forClass((Class) Map.class);
        verify(database, times(14)).insert(eq("seating_assignments"), assignments.capture());
        Map<Long, String> positionsByStudent = new LinkedHashMap<>();
        for (var assignment : assignments.getAllValues())
            positionsByStudent.put(
                    ((Number) assignment.get("student_id")).longValue(),
                    labels.get(assignment.get("layout_item_id")));
        assertEquals("1-1", positionsByStudent.get(101L));
        assertEquals("1-2", positionsByStudent.get(102L));
        assertEquals("1-7", positionsByStudent.get(107L));
        assertEquals("2-1", positionsByStudent.get(108L));
        assertEquals("2-2", positionsByStudent.get(109L));
        assertEquals("2-3", positionsByStudent.get(110L));
        assertEquals("2-7", positionsByStudent.get(114L));
        assertEquals(originalRoster, students);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void preserveKeepsExistingUsableSeatsAndFillsVacanciesInNumericRosterOrder() {
        Database database = mock(Database.class);
        AccessControl access = mock(AccessControl.class);
        when(access.user()).thenReturn(new CurrentUser(1, "admin", "管理员", "admin", true));
        when(database.list(contains("layout_items"), anyLong()))
                .thenReturn(
                        List.of(
                                seat("1", 100, 100, 1),
                                seat("2", 100, 200, 0),
                                seat("3", 100, 300, 1),
                                seat("4", 240, 100, 1)));
        when(database.list(contains("class_enrollments"), anyLong()))
                .thenReturn(
                        List.of(
                                Map.of("id", "110", "class_number", "10", "student_no", "100010"),
                                Map.of("id", "102", "class_number", "2", "student_no", "100002"),
                                Map.of("id", "101", "class_number", "1", "student_no", "100001")));
        when(database.list(contains("FROM seating_plans"), anyLong(), anyLong()))
                .thenReturn(List.of(Map.of("id", "15")));
        when(database.list(contains("FROM seating_assignments"), eq("15")))
                .thenReturn(
                        List.of(
                                Map.of("studentId", 101L, "seatId", 4L),
                                Map.of("studentId", 102L, "seatId", 2L)));
        when(database.insert(eq("seating_plans"), anyMap())).thenReturn(20L);
        when(database.count(contains("MAX(latest.version)"), anyLong())).thenReturn(1L);
        LayoutService service = new LayoutService(database, access, new LayoutTemplateService());

        assertEquals(20L, service.savePlan(1, Map.of("layoutId", "10", "mode", "preserve")));

        ArgumentCaptor<Map<String, Object>> assignments =
                ArgumentCaptor.forClass((Class) Map.class);
        verify(database, times(3)).insert(eq("seating_assignments"), assignments.capture());
        Map<Long, Long> seatsByStudent = new LinkedHashMap<>();
        for (var assignment : assignments.getAllValues())
            seatsByStudent.put(
                    ((Number) assignment.get("student_id")).longValue(),
                    ((Number) assignment.get("layout_item_id")).longValue());
        assertEquals(Map.of(101L, 4L, 102L, 1L, 110L, 3L), seatsByStudent);
    }

    private Map<String, Object> seat(String id, int x, int y, int usable) {
        return Map.of(
                "id",
                id,
                "kind",
                "seat",
                "x",
                BigDecimal.valueOf(x),
                "y",
                BigDecimal.valueOf(y),
                "width",
                BigDecimal.valueOf(100),
                "usable",
                usable);
    }
}
