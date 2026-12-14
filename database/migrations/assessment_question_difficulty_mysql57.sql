-- Run once when the application account cannot alter the schema.
ALTER TABLE assessment_bank_questions
  ADD COLUMN difficulty TINYINT UNSIGNED NOT NULL DEFAULT 3;
