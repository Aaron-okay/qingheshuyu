CREATE TABLE IF NOT EXISTS lesson_draw_notes (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  lesson_id BIGINT NOT NULL,
  lesson_student_id BIGINT NOT NULL,
  marked TINYINT UNSIGNED NOT NULL DEFAULT 0,
  note VARCHAR(1000) NULL,
  revision INT NOT NULL DEFAULT 1,
  updated_by BIGINT NOT NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_draw_note_student(lesson_student_id),
  KEY idx_draw_note_lesson(lesson_id),
  CONSTRAINT fk_draw_note_scope FOREIGN KEY(lesson_student_id,lesson_id) REFERENCES lesson_students(id,lesson_id),
  CONSTRAINT fk_draw_note_actor FOREIGN KEY(updated_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
