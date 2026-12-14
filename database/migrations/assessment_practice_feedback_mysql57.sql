-- Run once on existing installations when the service account cannot ALTER tables.
ALTER TABLE assessment_publications
  ADD COLUMN practice_feedback ENUM('score_and_explanation','explanation_only','answer_only')
  NOT NULL DEFAULT 'score_and_explanation';

ALTER TABLE assessment_paper_drafts
  ADD COLUMN practice_feedback ENUM('score_and_explanation','explanation_only','answer_only')
  NOT NULL DEFAULT 'score_and_explanation';
