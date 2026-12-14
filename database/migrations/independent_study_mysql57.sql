CREATE TABLE IF NOT EXISTS independent_study_grants (
 class_id BIGINT NOT NULL,
 question_id BIGINT NOT NULL,
 teacher_id BIGINT NOT NULL,
 question_revision INT NOT NULL,
 opens_at DATETIME(3) NOT NULL,
 closes_at DATETIME(3) NOT NULL,
 PRIMARY KEY(class_id,question_id,teacher_id),
 KEY idx_study_teacher(teacher_id,class_id,closes_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
