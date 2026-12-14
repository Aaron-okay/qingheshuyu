package cn.labmanager.persistence;

import cn.labmanager.common.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class Database {
  private final JdbcTemplate jdbc;
  private final ObjectMapper jsonMapper;
  private static final Set<String> TABLES =
      Set.of(
          "terms",
          "classes",
          "students",
          "class_enrollments",
          "teacher_classes",
          "courses",
          "rooms",
          "import_batches",
          "room_layout_versions",
          "layout_items",
          "room_devices",
          "room_device_events",
          "layout_drafts",
          "seating_plans",
          "seating_assignments",
          "time_periods",
          "timetable_versions",
          "timetable_entries",
          "timetable_entry_weeks",
          "lesson_sessions",
          "timetable_adjustments",
          "lesson_students",
          "draw_rounds",
          "draw_results",
          "lesson_draw_notes",
          "lesson_draw_note_events",
          "answer_records",
          "account_answer_attempts",
          "assessment_bank_questions",
          "assessment_paper_drafts",
          "assessment_publications",
          "assessment_publication_students",
          "assessment_attempt_links",
          "assessment_media",
          "assessment_import_batches",
          "assessment_access_batches",
          "behavior_events",
          "lesson_reviews",
          "venue_actions",
          "followup_tasks",
          "followup_task_logs",
          "display_sessions",
          "audit_logs",
          "student_support_profiles",
          "users");

  public Database(JdbcTemplate jdbc, ObjectMapper jsonMapper) {
    this.jdbc = jdbc;
    this.jsonMapper = jsonMapper;
  }

  public List<Map<String, Object>> list(String sql, Object... parameters) {
    return jdbc.query(
        sql,
        (result, rowNumber) -> {
          Map<String, Object> row = new LinkedHashMap<>();
          ResultSetMetaData metadata = result.getMetaData();
          for (int i = 1; i <= metadata.getColumnCount(); i++) {
            String label = metadata.getColumnLabel(i);
            Object value = result.getObject(i);
            if (label.equals("id") || label.endsWith("_id"))
              value = value == null ? null : value.toString();
            // MySQL DATETIME has no zone; serialize it explicitly as UTC.
            if (value instanceof LocalDateTime dateTime)
              value = dateTime.toInstant(ZoneOffset.UTC).toString();
            if (value instanceof Timestamp)
              value = result.getObject(i, LocalDateTime.class).toInstant(ZoneOffset.UTC).toString();
            if (value instanceof java.sql.Date date) value = date.toLocalDate().toString();
            if (value instanceof java.sql.Time time) value = time.toLocalTime().toString();
            row.put(label, value);
          }
          return row;
        },
        parameters);
  }

  public Map<String, Object> one(String sql, Object... parameters) {
    List<Map<String, Object>> rows = list(sql, parameters);
    if (rows.isEmpty()) throw new BusinessException(HttpStatus.NOT_FOUND, "记录不存在");
    return rows.get(0);
  }

  public long count(String sql, Object... parameters) {
    return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, parameters));
  }

  public int execute(String sql, Object... parameters) {
    return jdbc.update(sql, parameters);
  }

  public long insert(String table, Map<String, Object> fields) {
    if (!TABLES.contains(table)
        || fields.keySet().stream().anyMatch(key -> !key.matches("[a-z_]+")))
      throw new IllegalArgumentException("Unregistered table or column");
    String columns =
        String.join(",", fields.keySet().stream().map(column -> "`" + column + "`").toList());
    String placeholders = String.join(",", Collections.nCopies(fields.size(), "?"));
    GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
    PreparedStatementCreator statement =
        connection -> {
          PreparedStatement prepared =
              connection.prepareStatement(
                  "INSERT INTO `" + table + "` (" + columns + ") VALUES (" + placeholders + ")",
                  Statement.RETURN_GENERATED_KEYS);
          int parameter = 1;
          for (Object value : fields.values()) prepared.setObject(parameter++, value);
          return prepared;
        };
    jdbc.update(statement, keyHolder);
    return Objects.requireNonNull(keyHolder.getKey()).longValue();
  }

  public String json(Object value) {
    try {
      return jsonMapper.writeValueAsString(value);
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException(exception);
    }
  }

  public Object parse(String value) {
    try {
      return jsonMapper.readValue(value, Object.class);
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException(exception);
    }
  }
}
