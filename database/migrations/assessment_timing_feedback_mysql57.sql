-- Apply as the deployment operator, once, to the assessment database.
-- The original feedback values and existing practice deadlines are intentionally retained.
ALTER TABLE assessment_publications
  MODIFY COLUMN practice_feedback ENUM('score_and_explanation','explanation_only','answer_only','score_only')
    NOT NULL DEFAULT 'score_and_explanation',
  ADD COLUMN timed_practice TINYINT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN class_extension_minutes SMALLINT UNSIGNED NOT NULL DEFAULT 0;
ALTER TABLE assessment_paper_drafts
  MODIFY COLUMN practice_feedback ENUM('score_and_explanation','explanation_only','answer_only','score_only')
    NOT NULL DEFAULT 'score_and_explanation';
