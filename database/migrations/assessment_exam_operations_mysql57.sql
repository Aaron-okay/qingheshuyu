-- Manual upgrade for MySQL 5.7/8.0 installations where the application cannot alter its schema.
-- Run once, after assessment_practice_feedback_mysql57.sql and assessment_exam_release_mysql57.sql.
ALTER TABLE account_answer_attempts
  ADD COLUMN exam_extension_minutes SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN exam_last_activity_at DATETIME(3) NULL;

ALTER TABLE assessment_publications
  ADD COLUMN exam_grade_check_required TINYINT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN exam_grades_verified_at DATETIME(3) NULL;

ALTER TABLE assessment_paper_drafts
  ADD COLUMN exam_grade_check_required TINYINT UNSIGNED NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS assessment_exam_extensions (
 id BIGINT NOT NULL AUTO_INCREMENT, attempt_id BIGINT NOT NULL, actor_id BIGINT NOT NULL,
 minutes SMALLINT UNSIGNED NOT NULL, reason VARCHAR(500) NOT NULL,
 previous_deadline DATETIME(3) NOT NULL, new_deadline DATETIME(3) NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(id), KEY idx_exam_extension_attempt(attempt_id),
 CONSTRAINT fk_exam_extension_attempt FOREIGN KEY(attempt_id) REFERENCES account_answer_attempts(id),
 CONSTRAINT fk_exam_extension_actor FOREIGN KEY(actor_id) REFERENCES users(id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS assessment_exam_question_adjustments (
 publication_id BIGINT NOT NULL, question_key VARCHAR(80) NOT NULL,
 policy ENUM('award','exclude') NOT NULL, reason VARCHAR(500) NOT NULL, actor_id BIGINT NOT NULL,
 updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(publication_id,question_key),
 CONSTRAINT fk_exam_adjustment_publication FOREIGN KEY(publication_id) REFERENCES assessment_publications(id),
 CONSTRAINT fk_exam_adjustment_actor FOREIGN KEY(actor_id) REFERENCES users(id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS assessment_exam_official_grades (
 publication_id BIGINT NOT NULL, student_id BIGINT NOT NULL, attempt_id BIGINT NOT NULL,
 actor_id BIGINT NOT NULL, reason VARCHAR(500) NOT NULL,
 updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(publication_id,student_id), KEY idx_exam_official_attempt(attempt_id),
 CONSTRAINT fk_exam_official_roster FOREIGN KEY(publication_id,student_id) REFERENCES assessment_publication_students(publication_id,student_id),
 CONSTRAINT fk_exam_official_attempt FOREIGN KEY(attempt_id) REFERENCES account_answer_attempts(id),
 CONSTRAINT fk_exam_official_actor FOREIGN KEY(actor_id) REFERENCES users(id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
