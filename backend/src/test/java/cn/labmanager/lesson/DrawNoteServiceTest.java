package cn.labmanager.lesson;

import static cn.labmanager.common.Values.fields;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class DrawNoteServiceTest {
    private static final long LESSON_ID = 51;
    private static final long RESULT_ID = 71;
    private static final long PARTICIPANT_ID = 101;
    private static final long TEACHER_ID = 7;
    private final Database database = mock(Database.class);
    private final AccessControl access = mock(AccessControl.class);
    private final LessonService lessons = mock(LessonService.class);
    private final DrawNoteService notes = new DrawNoteService(database, access, lessons);

    @BeforeEach
    void authenticatedTeacherCanEditStartedLesson() {
        when(lessons.accessible(LESSON_ID, true)).thenReturn(Map.of("status", "in_progress"));
        when(database.one(anyString(), any(Object[].class)))
                .thenReturn(Map.of("lesson_student_id", Long.toString(PARTICIPANT_ID)));
        when(database.list(anyString(), any(Object[].class))).thenReturn(List.of());
        when(access.user())
                .thenReturn(new CurrentUser(TEACHER_ID, "teacher", "教师", "teacher", false));
    }

    @Test
    void createsStudentNoteAtRevisionOneAndAuditsOnlyIdentity() {
        Map<String, Object> saved =
                notes.save(
                        LESSON_ID,
                        RESULT_ID,
                        Map.of("marked", true, "note", "  下次追问思路  ", "revision", 0));

        assertEquals(Map.of("marked", true, "note", "下次追问思路", "revision", 1), saved);
        ArgumentCaptor<Map<String, Object>> savedFields = mapCaptor();
        verify(database).insert(eq("lesson_draw_notes"), savedFields.capture());
        assertEquals(
                fields(
                        "lesson_id",
                        LESSON_ID,
                        "lesson_student_id",
                        PARTICIPANT_ID,
                        "marked",
                        true,
                        "note",
                        "下次追问思路",
                        "revision",
                        1,
                        "updated_by",
                        TEACHER_ID),
                savedFields.getValue());
        verify(lessons).accessible(LESSON_ID, true);
        verify(access).audit("update_draw_note", "lesson_student", PARTICIPANT_ID);
        verify(database, never()).execute(anyString(), any(Object[].class));
        ArgumentCaptor<Map<String, Object>> event = mapCaptor();
        verify(database).insert(eq("lesson_draw_note_events"), event.capture());
        assertEquals("marked", event.getValue().get("event_type"));
        assertEquals(1, event.getValue().get("revision"));
        assertEquals(true, event.getValue().get("marked"));
        assertEquals("下次追问思路", event.getValue().get("note"));
        assertEquals(TEACHER_ID, event.getValue().get("actor_id"));
        assertEquals(LESSON_ID, event.getValue().get("lesson_id"));
        assertEquals(PARTICIPANT_ID, event.getValue().get("lesson_student_id"));
        assertInstanceOf(LocalDateTime.class, event.getValue().get("occurred_at"));
    }

    @Test
    void clearsMarkAndWhitespaceNoteWithoutStoringEmptyText() {
        Map<String, Object> saved =
                notes.save(
                        LESSON_ID,
                        RESULT_ID,
                        Map.of("marked", false, "note", " \n ", "revision", 0));

        assertEquals(false, saved.get("marked"));
        assertNull(saved.get("note"));
        ArgumentCaptor<Map<String, Object>> savedFields = mapCaptor();
        verify(database).insert(eq("lesson_draw_notes"), savedFields.capture());
        assertNull(savedFields.getValue().get("note"));
    }

    @Test
    void updatesExistingNoteWithCompareAndSwapAndReturnsNewRevision() {
        when(database.list(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("revision", 3, "marked", 1)));
        when(database.execute(anyString(), any(Object[].class))).thenReturn(1);

        assertEquals(
                Map.of("marked", false, "note", "已完成补答", "revision", 4),
                notes.save(
                        LESSON_ID,
                        RESULT_ID,
                        Map.of("marked", false, "note", "已完成补答", "revision", 3)));

        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(database).execute(query.capture(), parameters.capture());
        assertTrue(query.getValue().contains("lesson_student_id=? AND lesson_id=? AND revision=?"));
        assertArrayEquals(
                new Object[] {false, "已完成补答", TEACHER_ID, PARTICIPANT_ID, LESSON_ID, 3},
                parameters.getValue());
        verify(database, never()).insert(eq("lesson_draw_notes"), anyMap());
        ArgumentCaptor<Map<String, Object>> event = mapCaptor();
        verify(database).insert(eq("lesson_draw_note_events"), event.capture());
        assertEquals("unmarked", event.getValue().get("event_type"));
        assertEquals(false, event.getValue().get("marked"));
        assertEquals("已完成补答", event.getValue().get("note"));
        assertEquals(4, event.getValue().get("revision"));
        verify(access).audit("update_draw_note", "lesson_student", PARTICIPANT_ID);
    }

    @Test
    void staleRevisionCannotOverwriteAnotherTeachersNote() {
        when(database.list(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("revision", 4)));

        BusinessException failure =
                assertThrows(
                        BusinessException.class,
                        () ->
                                notes.save(
                                        LESSON_ID,
                                        RESULT_ID,
                                        Map.of("marked", true, "note", "旧内容", "revision", 3)));

        assertEquals(HttpStatus.CONFLICT, failure.getStatus());
        assertNoMutationOrAudit();
    }

    @Test
    void concurrentUpdateDetectedByAffectedRowsNeverReportsSuccessOrAudit() {
        when(database.list(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("revision", 3)));
        when(database.execute(anyString(), any(Object[].class))).thenReturn(0);

        BusinessException failure =
                assertThrows(
                        BusinessException.class,
                        () ->
                                notes.save(
                                        LESSON_ID,
                                        RESULT_ID,
                                        Map.of("marked", true, "revision", 3)));

        assertEquals(HttpStatus.CONFLICT, failure.getStatus());
        verify(database, never()).insert(anyString(), anyMap());
        verify(access, never()).audit(anyString(), anyString(), anyLong());
    }

    @Test
    void missingNoteCannotBeCreatedUsingANonzeroRevision() {
        BusinessException failure =
                assertThrows(
                        BusinessException.class,
                        () ->
                                notes.save(
                                        LESSON_ID,
                                        RESULT_ID,
                                        Map.of("marked", true, "revision", 2)));

        assertEquals(HttpStatus.CONFLICT, failure.getStatus());
        assertNoMutationOrAudit();
    }

    @ParameterizedTest
    @ValueSource(strings = {"scheduled", "cancelled"})
    void lessonMustHaveStartedBeforeNotesCanBeStored(String status) {
        when(lessons.accessible(LESSON_ID, true)).thenReturn(Map.of("status", status));

        assertThrows(
                BusinessException.class,
                () -> notes.save(LESSON_ID, RESULT_ID, Map.of("marked", true, "revision", 0)));

        verifyNoInteractions(database, access);
    }

    @Test
    void completedLessonStillAllowsFollowUpNotes() {
        when(lessons.accessible(LESSON_ID, true)).thenReturn(Map.of("status", "completed"));

        Map<String, Object> saved =
                notes.save(
                        LESSON_ID,
                        RESULT_ID,
                        Map.of("marked", true, "note", "课后补充反馈", "revision", 0));

        assertEquals("课后补充反馈", saved.get("note"));
        verify(access).audit("update_draw_note", "lesson_student", PARTICIPANT_ID);
    }

    @Test
    void missingOrCrossLessonDrawResultCannotReceiveANote() {
        when(database.one(anyString(), any(Object[].class)))
                .thenThrow(new BusinessException(HttpStatus.NOT_FOUND, "记录不存在"));

        BusinessException failure =
                assertThrows(
                        BusinessException.class,
                        () ->
                                notes.save(
                                        LESSON_ID,
                                        RESULT_ID,
                                        Map.of("marked", true, "revision", 0)));

        assertEquals(HttpStatus.NOT_FOUND, failure.getStatus());
        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(database).one(query.capture(), parameters.capture());
        assertTrue(query.getValue().contains("result.id=? AND result.lesson_id=?"));
        assertTrue(query.getValue().contains("result.status<>'voided'"));
        assertTrue(query.getValue().contains("round.status='active'"));
        assertArrayEquals(new Object[] {RESULT_ID, LESSON_ID}, parameters.getValue());
        assertNoMutationOrAudit();
    }

    @Test
    void unauthorizedTeacherCannotReadDrawResultsOrWriteNotes() {
        when(lessons.accessible(LESSON_ID, true))
                .thenThrow(new BusinessException(HttpStatus.FORBIDDEN, "没有权限"));

        BusinessException failure =
                assertThrows(
                        BusinessException.class,
                        () ->
                                notes.save(
                                        LESSON_ID,
                                        RESULT_ID,
                                        Map.of("marked", true, "revision", 0)));

        assertEquals(HttpStatus.FORBIDDEN, failure.getStatus());
        verifyNoInteractions(database, access);
    }

    @Test
    void nonBooleanMarksCannotBecomeAccidentalFlags() {
        for (Object invalidMark : List.of("false", 0, List.of(true))) {
            assertThrows(
                    BusinessException.class,
                    () ->
                            notes.save(
                                    LESSON_ID,
                                    RESULT_ID,
                                    Map.of("marked", invalidMark, "revision", 0)));
        }
        assertThrows(
                BusinessException.class,
                () -> notes.save(LESSON_ID, RESULT_ID, Map.of("revision", 0)));

        assertNoMutationOrAudit();
    }

    @Test
    void oversizedNotesAndInvalidRevisionsCannotBePersisted() {
        assertThrows(
                BusinessException.class,
                () ->
                        notes.save(
                                LESSON_ID,
                                RESULT_ID,
                                Map.of("marked", true, "note", "字".repeat(1001), "revision", 0)));
        for (Object revision : List.of(-1, "1.5", Integer.MAX_VALUE)) {
            assertThrows(
                    BusinessException.class,
                    () ->
                            notes.save(
                                    LESSON_ID,
                                    RESULT_ID,
                                    Map.of("marked", true, "revision", revision)));
        }

        assertNoMutationOrAudit();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void editingANoteWithoutChangingTheFlagProducesAnUpdateEvent(boolean marked) {
        when(database.list(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("revision", 2, "marked", marked)));
        when(database.execute(anyString(), any(Object[].class))).thenReturn(1);

        notes.save(LESSON_ID, RESULT_ID, Map.of("marked", marked, "note", "补充详情", "revision", 2));

        ArgumentCaptor<Map<String, Object>> event = mapCaptor();
        verify(database).insert(eq("lesson_draw_note_events"), event.capture());
        assertEquals("updated", event.getValue().get("event_type"));
        assertEquals("补充详情", event.getValue().get("note"));
        assertEquals(3, event.getValue().get("revision"));
    }

    @Test
    void remarkingACancelledNoteStartsANewMarkedEvent() {
        when(database.list(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("revision", 4, "marked", 0)));
        when(database.execute(anyString(), any(Object[].class))).thenReturn(1);

        notes.save(LESSON_ID, RESULT_ID, Map.of("marked", true, "note", "仍需跟进", "revision", 4));

        ArgumentCaptor<Map<String, Object>> event = mapCaptor();
        verify(database).insert(eq("lesson_draw_note_events"), event.capture());
        assertEquals("marked", event.getValue().get("event_type"));
        assertEquals(5, event.getValue().get("revision"));
    }

    @Test
    void eventFailurePreventsAuditAndSaveRunsInsideOneTransaction() throws Exception {
        when(database.insert(eq("lesson_draw_note_events"), anyMap()))
                .thenThrow(new IllegalStateException("history persistence failed"));

        assertThrows(
                IllegalStateException.class,
                () -> notes.save(LESSON_ID, RESULT_ID, Map.of("marked", true, "revision", 0)));

        assertNotNull(
                DrawNoteService.class
                        .getMethod("save", long.class, long.class, Map.class)
                        .getAnnotation(Transactional.class));
        var order = inOrder(database);
        order.verify(database).insert(eq("lesson_draw_notes"), anyMap());
        order.verify(database).insert(eq("lesson_draw_note_events"), anyMap());
        verify(access, never()).audit(anyString(), anyString(), anyLong());
    }

    @Test
    void historyUsesClassAuthorizationAndTheResultScopedToTheRequestedLesson() {
        var event =
                fields(
                        "id",
                        "501",
                        "revision",
                        2,
                        "marked",
                        0,
                        "note",
                        "已跟进",
                        "event_type",
                        "unmarked");
        when(database.list(anyString(), any(Object[].class)))
                .thenReturn(new ArrayList<>(List.of(event)));

        assertEquals(false, notes.history(LESSON_ID, RESULT_ID).get(0).get("marked"));

        verify(lessons).accessible(LESSON_ID, false);
        verify(database).one(contains("WHERE id=? AND lesson_id=?"), eq(RESULT_ID), eq(LESSON_ID));
        verify(database)
                .list(
                        contains("WHERE event.lesson_id=? AND event.lesson_student_id=?"),
                        eq(LESSON_ID),
                        eq(Long.toString(PARTICIPANT_ID)));
        assertNoMutationOrAudit();
    }

    @Test
    void unauthorizedHistoryCannotReadAnyDrawOrNoteData() {
        when(lessons.accessible(LESSON_ID, false))
                .thenThrow(new BusinessException(HttpStatus.FORBIDDEN, "没有权限"));

        assertThrows(BusinessException.class, () -> notes.history(LESSON_ID, RESULT_ID));

        verifyNoInteractions(database, access);
    }

    @Test
    void crossLessonResultCannotReadHistory() {
        when(database.one(anyString(), any(Object[].class)))
                .thenThrow(new BusinessException(HttpStatus.NOT_FOUND, "记录不存在"));

        assertThrows(BusinessException.class, () -> notes.history(LESSON_ID, RESULT_ID));

        verify(database, never()).list(anyString(), any(Object[].class));
    }

    private void assertNoMutationOrAudit() {
        verify(database, never()).insert(anyString(), anyMap());
        verify(database, never()).execute(anyString(), any(Object[].class));
        verify(access, never()).audit(anyString(), anyString(), anyLong());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ArgumentCaptor<Map<String, Object>> mapCaptor() {
        return ArgumentCaptor.forClass((Class) Map.class);
    }
}
