-- Run once on an existing database when the application cannot ALTER tables.
ALTER TABLE assessment_publications
  ADD COLUMN exam_score_release ENUM('on_submit','after_class','manual') NULL,
  ADD COLUMN exam_review_release ENUM('after_batch','manual','never') NULL,
  ADD COLUMN exam_scores_released_at DATETIME(3) NULL,
  ADD COLUMN exam_review_released_at DATETIME(3) NULL;

ALTER TABLE assessment_paper_drafts
  ADD COLUMN exam_score_release ENUM('on_submit','after_class','manual') NULL,
  ADD COLUMN exam_review_release ENUM('after_batch','manual','never') NULL;
