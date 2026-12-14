-- Apply to the local database only. Existing notes retain their original actor and time.
CREATE TABLE IF NOT EXISTS lesson_draw_note_events (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  lesson_id BIGINT NOT NULL,
  lesson_student_id BIGINT NOT NULL,
  revision INT NOT NULL,
  marked TINYINT UNSIGNED NOT NULL,
  note VARCHAR(1000) NULL,
  event_type ENUM('marked','unmarked','updated','imported') NOT NULL,
  actor_id BIGINT NOT NULL,
  occurred_at DATETIME(3) NOT NULL,
  UNIQUE KEY uk_draw_note_event_revision(lesson_student_id,revision),
  KEY idx_draw_note_event_time(occurred_at,id),
  KEY idx_draw_note_event_lesson(lesson_id,occurred_at,id),
  CONSTRAINT fk_draw_note_event_scope FOREIGN KEY(lesson_student_id,lesson_id) REFERENCES lesson_students(id,lesson_id),
  CONSTRAINT fk_draw_note_event_actor FOREIGN KEY(actor_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO lesson_draw_note_events
  (lesson_id,lesson_student_id,revision,marked,note,event_type,actor_id,occurred_at)
SELECT lesson_id,lesson_student_id,revision,marked,note,'imported',updated_by,updated_at
FROM lesson_draw_notes;
