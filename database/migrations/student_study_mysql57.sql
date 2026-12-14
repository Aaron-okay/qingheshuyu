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
