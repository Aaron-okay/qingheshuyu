package cn.labmanager.lesson;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.persistence.Database;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DrawSchemaMigrationTest {
    private final Database database = mock(Database.class);
    private final DrawSchemaMigration migration = new DrawSchemaMigration(database);

    @Test
    void existingNotesDoNotPreventCreatingTheNewHistoryTable() throws Exception {
        when(database.count(anyString(), eq("lesson_draw_notes"))).thenReturn(1L);
        when(database.count(anyString(), eq("lesson_draw_note_events"))).thenReturn(0L);

        migration.run();

        verify(database, never())
                .execute(contains("CREATE TABLE IF NOT EXISTS lesson_draw_notes ("));
        verify(database).execute(contains("CREATE TABLE IF NOT EXISTS lesson_draw_note_events ("));
        verify(database).execute(contains("INSERT IGNORE INTO lesson_draw_note_events"));
    }

    @Test
    void repeatedStartupImportsOnlyTheOriginalRemainingSnapshot() throws Exception {
        when(database.count(anyString(), any(Object[].class))).thenReturn(1L);

        migration.run();
        migration.run();

        ArgumentCaptor<String> statements = ArgumentCaptor.forClass(String.class);
        verify(database, times(2)).execute(statements.capture());
        for (String statement : statements.getAllValues()) {
            assertTrue(statement.startsWith("INSERT IGNORE INTO lesson_draw_note_events"));
            assertTrue(statement.contains("revision,marked,note,'imported',updated_by,updated_at"));
            assertFalse(statement.contains("UTC_TIMESTAMP"));
            assertFalse(statement.contains("UPDATE"));
        }
    }
}
