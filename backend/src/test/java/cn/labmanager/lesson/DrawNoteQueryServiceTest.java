package cn.labmanager.lesson;

import static cn.labmanager.common.Values.fields;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

class DrawNoteQueryServiceTest {
    private final Database database = mock(Database.class);
    private final AccessControl access = mock(AccessControl.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-12T16:05:00Z"), ZoneOffset.UTC);
    private final DrawNoteQueryService notes = new DrawNoteQueryService(database, access, clock);

    @BeforeEach
    void authorizeOnlyTheTeachersClasses() {
        when(access.classFilter("lesson.class_id"))
                .thenReturn(
                        "lesson.class_id IN (SELECT class_id FROM teacher_classes WHERE"
                            + " user_id=7)");
        when(database.list(anyString(), any(Object[].class))).thenReturn(List.of());
        when(database.count(anyString(), any(Object[].class))).thenReturn(17L);
    }

    @Test
    void defaultsToTheSchoolDayRatherThanUtcDay() {
        Map<String, Object> result = notes.list(Map.of());

        assertEquals(Map.of("items", List.of(), "total", 17L, "page", 1, "pageSize", 20), result);
        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(database).count(anyString(), parameters.capture());
        assertArrayEquals(
                new Object[] {
                    LocalDateTime.parse("2026-10-12T16:00:00"),
                    LocalDateTime.parse("2026-10-13T16:00:00")
                },
                parameters.getValue());
        verify(database)
                .list(
                        contains("entry.occurred_at>=? AND entry.occurred_at<?"),
                        eq(LocalDateTime.parse("2026-10-12T16:00:00")),
                        eq(LocalDateTime.parse("2026-10-13T16:00:00")),
                        eq(20),
                        eq(0L));
    }

    @Test
    void dateRangeUsesInclusiveLocalDatesAndExclusiveNextMidnight() {
        notes.list(Map.of("start", "2024-02-28", "end", "2024-03-01"));

        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(database).count(anyString(), parameters.capture());
        assertArrayEquals(
                new Object[] {
                    LocalDateTime.parse("2024-02-27T16:00:00"),
                    LocalDateTime.parse("2024-03-01T16:00:00")
                },
                parameters.getValue());
    }

    @Test
    void currentMarksIgnoreDateFiltersAndStillApplyTheTeacherScope() {
        notes.list(Map.of("mode", "marked", "start", "invalid", "end", "1900-01-01"));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(database).list(sql.capture(), eq(20), eq(0L));
        assertTrue(sql.getValue().contains("note.marked=1"));
        assertTrue(sql.getValue().contains("WHERE user_id=7"));
        assertTrue(sql.getValue().contains("ORDER BY note.updated_at DESC,note.id DESC"));
        assertFalse(sql.getValue().contains("occurred_at>=?"));
        assertTrue(sql.getValue().contains("'current' event_type"));
    }

    @Test
    void filtersAndPaginationRemainParameterizedAndWildcardsAreLiteral() {
        notes.list(
                Map.of(
                        "mode",
                        "marked",
                        "classId",
                        "51",
                        "keyword",
                        "  张_%!' OR 1=1  ",
                        "page",
                        "3",
                        "pageSize",
                        "50"));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(database).list(sql.capture(), parameters.capture());
        assertTrue(sql.getValue().contains("lesson.class_id=?"));
        assertTrue(sql.getValue().contains("participant.display_name_snapshot LIKE ? ESCAPE '!'"));
        assertTrue(sql.getValue().contains("student.student_no LIKE ? ESCAPE '!'"));
        assertFalse(sql.getValue().contains("张"));
        assertArrayEquals(
                new Object[] {51L, "%张!_!%!!' OR 1=1%", "%张!_!%!!' OR 1=1%", 50, 100L},
                parameters.getValue());
    }

    @Test
    void eventTimeAndCurrentFlagAreDistinctAndFlagsAreJsonBooleans() {
        when(database.list(anyString(), any(Object[].class)))
                .thenReturn(
                        List.of(
                                fields(
                                        "marked",
                                        1,
                                        "current_marked",
                                        0,
                                        "event_type",
                                        "marked",
                                        "note",
                                        "当时提醒")));

        Map<String, Object> result = notes.list(Map.of());
        @SuppressWarnings("unchecked")
        Map<String, Object> event = ((List<Map<String, Object>>) result.get("items")).get(0);
        assertEquals(true, event.get("marked"));
        assertEquals(false, event.get("current_marked"));
        assertEquals("当时提醒", event.get("note"));
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(database).list(sql.capture(), any(Object[].class));
        assertTrue(sql.getValue().contains("entry.marked,note.marked current_marked,entry.note"));
        assertTrue(sql.getValue().contains("ORDER BY entry.occurred_at DESC,entry.id DESC"));
        assertTrue(sql.getValue().contains("result.status IN ('selected','answered')"));
        assertFalse(sql.getValue().contains("support"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-02-30", "2026-10-1", "2026/10/13", "2026-10-13T08:00:00", ""})
    void invalidDatesProduceBadRequestBeforeAnyDatabaseRead(String date) {
        BusinessException failure =
                assertThrows(BusinessException.class, () -> notes.list(Map.of("start", date)));
        assertEquals(HttpStatus.BAD_REQUEST, failure.getStatus());
        verifyNoInteractions(database);
    }

    @Test
    void reversedOrOverlongDateRangesAreRejectedWhile370DaysIsAllowed() {
        assertThrows(
                BusinessException.class,
                () -> notes.list(Map.of("start", "2026-10-13", "end", "2026-10-12")));
        assertThrows(
                BusinessException.class,
                () -> notes.list(Map.of("start", "2026-01-01", "end", "2027-01-06")));
        verifyNoInteractions(database);
        assertDoesNotThrow(() -> notes.list(Map.of("start", "2026-01-01", "end", "2027-01-05")));
    }

    @Test
    void invalidModesIdsPagesAndOversizedKeywordsAreRejected() {
        for (Map<String, String> query :
                List.of(
                        Map.of("mode", "all"),
                        Map.of("classId", "0"),
                        Map.of("classId", "no"),
                        Map.of("page", "0"),
                        Map.of("page", "1.5"),
                        Map.of("pageSize", "101"),
                        Map.of("pageSize", "0"),
                        Map.of("keyword", "字".repeat(101)))) {
            assertThrows(BusinessException.class, () -> notes.list(query));
        }
        verifyNoInteractions(database);
    }

    @Test
    void largePageCannotOverflowToANegativeOffset() {
        notes.list(
                Map.of(
                        "mode",
                        "marked",
                        "page",
                        Integer.toString(Integer.MAX_VALUE),
                        "pageSize",
                        "100"));

        verify(database).list(anyString(), eq(100), eq(214748364600L));
    }

    @Test
    void unauthorizedQueryCannotReadEventsOrCurrentNotes() {
        when(access.classFilter(anyString()))
                .thenThrow(new BusinessException(HttpStatus.FORBIDDEN, "没有权限"));

        assertThrows(BusinessException.class, () -> notes.list(Map.of()));

        verifyNoInteractions(database);
    }
}
