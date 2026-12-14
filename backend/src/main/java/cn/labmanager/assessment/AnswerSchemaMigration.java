package cn.labmanager.assessment;

import cn.labmanager.persistence.Database;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class AnswerSchemaMigration implements CommandLineRunner {
  private final Database database;

  public AnswerSchemaMigration(Database database) {
    this.database = database;
  }

  @Override
  public void run(String... args) throws Exception {
    try (var stream = new ClassPathResource("account_answer_schema.sql").getInputStream()) {
      for (String statement :
          new String(stream.readAllBytes(), StandardCharsets.UTF_8).split(";")) {
        if (statement.isBlank()) continue;
        var table =
            java.util.regex.Pattern.compile("CREATE TABLE IF NOT EXISTS ([a-z_]+)")
                .matcher(statement);
        if (!table.find()) throw new IllegalStateException("答题表升级脚本格式无效");
        if (database.count(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND"
                    + " table_name=?",
                table.group(1))
            == 0) database.execute(statement);
      }
    }
    addColumn("assessment_bank_questions", "difficulty", "TINYINT UNSIGNED NOT NULL DEFAULT 3");
    addColumn("assessment_bank_questions", "course_id", "BIGINT NULL");
    addColumn("assessment_bank_questions", "shared_to_course", "TINYINT UNSIGNED NOT NULL DEFAULT 0");
    if (database.count(
            "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND"
                + " table_name='assessment_bank_questions' AND index_name='idx_assessment_bank_course'")
        == 0)
      database.execute(
          "ALTER TABLE assessment_bank_questions ADD INDEX idx_assessment_bank_course"
              + " (course_id,shared_to_course,status,id)");
    addColumn(
        "account_answer_attempts",
        "submission_reason",
        "ENUM('manual','timeout','teacher_closed') NULL");
    if (database.count(
            "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()"
                + " AND table_name='account_answer_attempts' AND column_name='status'"
                + " AND column_type='enum(''in_progress'',''submitted'')'") > 0)
      database.execute(
          "ALTER TABLE account_answer_attempts MODIFY COLUMN"
              + " status ENUM('in_progress','submitted','closed') NOT NULL DEFAULT 'in_progress'");
    addColumn(
        "assessment_publications",
        "answer_release",
        "ENUM('on_submit','after_close') NOT NULL DEFAULT 'on_submit'");
    addColumn("assessment_publications", "practice_feedback", PracticeFeedback.COLUMN_DEFINITION);
    addColumn("assessment_publications", "grade_thresholds", "JSON NULL");
    addColumn("assessment_paper_drafts", "grade_thresholds", "JSON NULL");
    addColumn("assessment_publications", "leaderboard_enabled", "TINYINT UNSIGNED NOT NULL DEFAULT 0");
    addColumn("assessment_paper_drafts", "practice_feedback", PracticeFeedback.COLUMN_DEFINITION);
    for (String table : java.util.List.of("assessment_publications", "assessment_paper_drafts")) {
      if (database.count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()"
          + " AND table_name=? AND column_name='practice_feedback' AND column_type LIKE '%score_only%'", table) == 0)
        database.execute("ALTER TABLE " + table + " MODIFY COLUMN practice_feedback " + PracticeFeedback.COLUMN_DEFINITION);
    }
    addColumn("assessment_publications", "timed_practice", "TINYINT UNSIGNED NOT NULL DEFAULT 0");
    addColumn("assessment_publications", "class_extension_minutes", "SMALLINT UNSIGNED NOT NULL DEFAULT 0");
    for (String table : java.util.List.of("assessment_publications", "assessment_paper_drafts")) {
      addColumn(table, "exam_score_release", ExamRelease.SCORE_COLUMN);
      addColumn(table, "exam_review_release", ExamRelease.REVIEW_COLUMN);
    }
    addColumn("assessment_publications", "exam_scores_released_at", "DATETIME(3) NULL");
    addColumn("assessment_publications", "exam_review_released_at", "DATETIME(3) NULL");
    addColumn("assessment_publications", "exam_grade_check_required", "TINYINT UNSIGNED NOT NULL DEFAULT 0");
    addColumn("assessment_publications", "exam_grades_verified_at", "DATETIME(3) NULL");
    addColumn("assessment_paper_drafts", "exam_grade_check_required", "TINYINT UNSIGNED NOT NULL DEFAULT 0");
    addColumn("account_answer_attempts", "exam_extension_minutes", "SMALLINT UNSIGNED NOT NULL DEFAULT 0");
    addColumn("account_answer_attempts", "exam_last_activity_at", "DATETIME(3) NULL");
    addColumn(
        "assessment_publications",
        "purpose",
        "ENUM('regular','correction','makeup') NOT NULL DEFAULT 'regular'");
    addColumn("assessment_publications", "source_publication_id", "BIGINT NULL");
    addColumn("assessment_publications", "publication_batch_id", "BIGINT NULL");
    if (database.count(
            "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND"
                + " table_name='assessment_publications' AND"
                + " index_name='uk_assessment_publication_batch_class'")
        == 0) {
      database.execute(
          "ALTER TABLE assessment_publications ADD UNIQUE INDEX"
              + " uk_assessment_publication_batch_class (publication_batch_id,class_id)");
    }
    addColumn("account_answer_responses", "excluded_options", "JSON NULL");
    addColumn("account_answer_attempts", "timing_question_key", "VARCHAR(80) NULL");
    addColumn("account_answer_attempts", "timing_client_id", "CHAR(32) NULL");
    addColumn("account_answer_attempts", "timing_updated_at", "DATETIME(3) NULL");
    addColumn("account_answer_attempts", "last_answer_saved_at", "DATETIME(3) NULL");
    addColumn(
        "account_answer_attempts", "active_timer_enabled", "TINYINT UNSIGNED NOT NULL DEFAULT 0");
    addColumn("account_answer_responses", "time_spent_milliseconds", "BIGINT UNSIGNED NULL");
    if (database.count(
            "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND"
                + " table_name='account_answer_responses' AND"
                + " index_name='idx_answer_response_question'")
        == 0) {
      database.execute(
          "ALTER TABLE account_answer_responses ADD INDEX idx_answer_response_question"
              + " (question_key)");
    }
  }

  private void addColumn(String table, String column, String definition) {
    if (database.count(
            "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()"
                + " AND table_name=? AND column_name=?",
            table,
            column)
        == 0) {
      database.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
    }
  }
}
