CREATE TABLE IF NOT EXISTS assessment_leaderboard_versions (
  publication_id BIGINT NOT NULL,
  revision BIGINT UNSIGNED NOT NULL,
  PRIMARY KEY (publication_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS account_answer_attempts (
  id BIGINT NOT NULL AUTO_INCREMENT,
  owner_id BIGINT NOT NULL,
  paper_version VARCHAR(60) NOT NULL,
  paper_snapshot JSON NOT NULL,
  mode ENUM('practice','exam') NOT NULL,
  status ENUM('in_progress','submitted','closed') NOT NULL DEFAULT 'in_progress',
  started_at DATETIME(3) NOT NULL,
  deadline_at DATETIME(3) NULL,
  paused_at DATETIME(3) NULL,
  paused_milliseconds BIGINT UNSIGNED NOT NULL DEFAULT 0,
  timing_question_key VARCHAR(80) NULL,
  timing_client_id CHAR(32) NULL,
  timing_updated_at DATETIME(3) NULL,
  last_answer_saved_at DATETIME(3) NULL,
  active_timer_enabled TINYINT UNSIGNED NOT NULL DEFAULT 0,
 exam_extension_minutes SMALLINT UNSIGNED NOT NULL DEFAULT 0, exam_last_activity_at DATETIME(3) NULL,
  submitted_at DATETIME(3) NULL,
  submission_reason ENUM('manual','timeout','teacher_closed') NULL,
  total_score SMALLINT UNSIGNED NULL,
  correct_count SMALLINT UNSIGNED NULL,
  revision INT UNSIGNED NOT NULL DEFAULT 0,
  active_slot TINYINT GENERATED ALWAYS AS (CASE WHEN status='in_progress' THEN 1 ELSE NULL END) STORED,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_account_answer_active (owner_id,paper_version,mode,active_slot),
  KEY idx_account_answer_owner (owner_id,mode,id),
  KEY idx_account_answer_deadline (status,deadline_at),
  CONSTRAINT fk_account_answer_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS account_answer_responses (
  attempt_id BIGINT NOT NULL,
  question_key VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  response JSON NULL,
  excluded_options JSON NULL,
  time_spent_milliseconds BIGINT UNSIGNED NULL,
  marked TINYINT UNSIGNED NOT NULL DEFAULT 0,
  checked TINYINT UNSIGNED NOT NULL DEFAULT 0,
  is_correct TINYINT UNSIGNED NULL,
  score SMALLINT UNSIGNED NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (attempt_id,question_key),
  KEY idx_answer_response_question (question_key),
  CONSTRAINT fk_account_response_attempt FOREIGN KEY (attempt_id) REFERENCES account_answer_attempts(id) ON DELETE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS student_question_favorites (
  id BIGINT NOT NULL AUTO_INCREMENT,
  owner_id BIGINT NOT NULL,
  identity_key VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  source_attempt_id BIGINT NOT NULL,
  question_key VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  question_type VARCHAR(16) NOT NULL,
  chapter VARCHAR(100) NOT NULL,
  prompt TEXT NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_student_favorite_version (owner_id,identity_key),
  KEY idx_student_favorite_recent (owner_id,id),
  CONSTRAINT fk_student_favorite_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_student_favorite_attempt FOREIGN KEY (source_attempt_id) REFERENCES account_answer_attempts(id) ON DELETE CASCADE
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS student_question_notes (
  id BIGINT NOT NULL AUTO_INCREMENT,
  owner_id BIGINT NOT NULL,
  attempt_id BIGINT NOT NULL,
  question_key VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  chapter VARCHAR(100) NOT NULL,
  prompt TEXT NOT NULL,
  content TEXT NOT NULL,
  revision INT UNSIGNED NOT NULL DEFAULT 1,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_student_note_question (attempt_id,question_key),
  KEY idx_student_note_owner_time (owner_id,updated_at,id),
  CONSTRAINT fk_student_note_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_student_note_attempt FOREIGN KEY (attempt_id) REFERENCES account_answer_attempts(id) ON DELETE CASCADE
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS teacher_question_courses (
 user_id BIGINT NOT NULL, course_id BIGINT NOT NULL, PRIMARY KEY(user_id,course_id),
 CONSTRAINT fk_question_course_teacher FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE,
 CONSTRAINT fk_question_course_course FOREIGN KEY(course_id) REFERENCES courses(id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS assessment_bank_questions (
 id BIGINT NOT NULL AUTO_INCREMENT, owner_id BIGINT NOT NULL,
 grade VARCHAR(40) NOT NULL DEFAULT '', chapter VARCHAR(100) NOT NULL DEFAULT '', knowledge VARCHAR(100) NOT NULL DEFAULT '',
 difficulty TINYINT UNSIGNED NOT NULL DEFAULT 3, body JSON NOT NULL, revision INT UNSIGNED NOT NULL DEFAULT 1,
 course_id BIGINT NULL, shared_to_course TINYINT UNSIGNED NOT NULL DEFAULT 0,
 status ENUM('active','archived') NOT NULL DEFAULT 'active',
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(id), KEY idx_assessment_bank_owner(owner_id,status,id),
 KEY idx_assessment_bank_course(course_id,shared_to_course,status,id),
 CONSTRAINT fk_assessment_bank_owner FOREIGN KEY(owner_id) REFERENCES users(id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_media (
 id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, owner_id BIGINT NOT NULL,
 original_name VARCHAR(180) NOT NULL, mime_type VARCHAR(40) NOT NULL, byte_size INT UNSIGNED NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), PRIMARY KEY(id), KEY idx_assessment_media_owner(owner_id),
 CONSTRAINT fk_assessment_media_owner FOREIGN KEY(owner_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_import_batches (
 id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, owner_id BIGINT NOT NULL, payload JSON NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), expires_at DATETIME(3) NOT NULL, consumed_at DATETIME(3) NULL,
 PRIMARY KEY(id), KEY idx_assessment_import_owner(owner_id,expires_at),
 CONSTRAINT fk_assessment_import_owner FOREIGN KEY(owner_id) REFERENCES users(id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_publication_batches (
 id BIGINT NOT NULL AUTO_INCREMENT, owner_id BIGINT NOT NULL,
 request_key CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_fingerprint CHAR(64) CHARACTER SET ascii NOT NULL,
 paper_version CHAR(64) CHARACTER SET ascii NULL,
 PRIMARY KEY(id), UNIQUE KEY uk_assessment_publication_request(owner_id,request_key),
 CONSTRAINT fk_assessment_publication_batch_owner FOREIGN KEY(owner_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_publications (
 id BIGINT NOT NULL AUTO_INCREMENT, owner_id BIGINT NOT NULL, class_id BIGINT NOT NULL, title VARCHAR(120) NOT NULL,
 mode ENUM('practice','exam') NOT NULL, opens_at DATETIME(3) NOT NULL, closes_at DATETIME(3) NOT NULL,
 duration_minutes SMALLINT UNSIGNED NOT NULL DEFAULT 20, paper_snapshot JSON NOT NULL,
 question_count SMALLINT UNSIGNED NOT NULL, maximum_score SMALLINT UNSIGNED NOT NULL,
 status ENUM('published','closed') NOT NULL DEFAULT 'published', created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 answer_release ENUM('on_submit','after_close') NOT NULL DEFAULT 'on_submit',
 practice_feedback ENUM('score_and_explanation','explanation_only','answer_only') NOT NULL DEFAULT 'score_and_explanation',
 grade_thresholds JSON NULL,
 leaderboard_enabled TINYINT UNSIGNED NOT NULL DEFAULT 0,
 exam_score_release ENUM('on_submit','after_class','manual') NULL,
 exam_review_release ENUM('after_batch','manual','never') NULL,
 exam_scores_released_at DATETIME(3) NULL, exam_review_released_at DATETIME(3) NULL,
 exam_grade_check_required TINYINT UNSIGNED NOT NULL DEFAULT 0, exam_grades_verified_at DATETIME(3) NULL,
 purpose ENUM('regular','correction','makeup') NOT NULL DEFAULT 'regular', source_publication_id BIGINT NULL,
 publication_batch_id BIGINT NULL,
 PRIMARY KEY(id), KEY idx_assessment_publication_class(class_id,created_at),
 UNIQUE KEY uk_assessment_publication_batch_class(publication_batch_id,class_id),
 CONSTRAINT fk_assessment_publication_owner FOREIGN KEY(owner_id) REFERENCES users(id),
 CONSTRAINT fk_assessment_publication_class FOREIGN KEY(class_id) REFERENCES classes(id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_publication_students (
 publication_id BIGINT NOT NULL, student_id BIGINT NOT NULL, name_snapshot VARCHAR(80) NOT NULL, student_no_snapshot VARCHAR(64) NOT NULL,
 PRIMARY KEY(publication_id,student_id), KEY idx_assessment_participant_student(student_id,publication_id),
 CONSTRAINT fk_assessment_participant_publication FOREIGN KEY(publication_id) REFERENCES assessment_publications(id),
 CONSTRAINT fk_assessment_participant_student FOREIGN KEY(student_id) REFERENCES students(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_attempt_links (
 attempt_id BIGINT NOT NULL, publication_id BIGINT NOT NULL, student_id BIGINT NOT NULL,
 teacher_marked TINYINT UNSIGNED NOT NULL DEFAULT 0, teacher_note VARCHAR(1000) NULL, note_revision INT UNSIGNED NOT NULL DEFAULT 0,
 PRIMARY KEY(attempt_id), KEY idx_assessment_link_student(publication_id,student_id,attempt_id),
 CONSTRAINT fk_assessment_link_attempt FOREIGN KEY(attempt_id) REFERENCES account_answer_attempts(id),
 CONSTRAINT fk_assessment_link_participant FOREIGN KEY(publication_id,student_id) REFERENCES assessment_publication_students(publication_id,student_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_lecture_drafts (
 owner_id BIGINT NOT NULL, source_publication_id BIGINT NOT NULL, question_keys JSON NOT NULL,
 revision INT UNSIGNED NOT NULL DEFAULT 1, published_publication_id BIGINT NULL,
 updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(owner_id,source_publication_id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_paper_drafts (
 id BIGINT NOT NULL AUTO_INCREMENT, owner_id BIGINT NOT NULL, title VARCHAR(120) NOT NULL,
 mode ENUM('practice','exam') NOT NULL, duration_minutes SMALLINT UNSIGNED NOT NULL,
 answer_release ENUM('on_submit','after_close') NOT NULL DEFAULT 'on_submit',
 practice_feedback ENUM('score_and_explanation','explanation_only','answer_only') NOT NULL DEFAULT 'score_and_explanation',
 grade_thresholds JSON NULL,
 exam_score_release ENUM('on_submit','after_class','manual') NULL,
 exam_review_release ENUM('after_batch','manual','never') NULL,
 exam_grade_check_required TINYINT UNSIGNED NOT NULL DEFAULT 0,
 paper_snapshot JSON NOT NULL, question_count SMALLINT UNSIGNED NOT NULL,
 maximum_score SMALLINT UNSIGNED NOT NULL, revision INT UNSIGNED NOT NULL DEFAULT 1,
 updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(id), KEY idx_assessment_draft_owner(owner_id,id),
 CONSTRAINT fk_assessment_draft_owner FOREIGN KEY(owner_id) REFERENCES users(id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_access_batches (
 id BIGINT NOT NULL AUTO_INCREMENT, class_id BIGINT NOT NULL, issued_by BIGINT NOT NULL,
 student_count INT UNSIGNED NOT NULL, expires_at DATETIME(3) NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(id), KEY idx_access_batch_class(class_id,id), KEY idx_access_batch_expiry(expires_at),
 CONSTRAINT fk_access_batch_class FOREIGN KEY(class_id) REFERENCES classes(id),
 CONSTRAINT fk_access_batch_issuer FOREIGN KEY(issued_by) REFERENCES users(id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS assessment_access_secrets (
 batch_id BIGINT NOT NULL, student_id BIGINT NOT NULL,
 password_fingerprint BINARY(32) NOT NULL, encrypted_payload VARBINARY(1024) NOT NULL,
 PRIMARY KEY(batch_id,student_id), KEY idx_access_secret_student(student_id),
 CONSTRAINT fk_access_secret_batch FOREIGN KEY(batch_id) REFERENCES assessment_access_batches(id),
 CONSTRAINT fk_access_secret_student FOREIGN KEY(student_id) REFERENCES students(id)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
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
