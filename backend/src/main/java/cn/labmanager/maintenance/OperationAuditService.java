package cn.labmanager.maintenance;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class OperationAuditService {
  private static final int PAGE_SIZE = 30;
  private static final int MAX_CLASSES = 200;
  private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
  private static final Set<Integer> VALID_DAYS = Set.of(7, 30, 90);
  private static final Set<String> CATEGORIES = Set.of("all", "account", "term", "exam", "system");
  private static final List<Rule> RULES = List.of(
      new Rule("account", "account", "create", "创建教师账号"),
      new Rule("account", "account", "update", "更新教师账号"),
      new Rule("account", "account", "disable_teacher", "停用教师账号"),
      new Rule("account", "account", "change_teacher_scope", "调整教师任教范围"),
      new Rule("account", "account", "reset_password", "重置教师密码"),
      new Rule("account", "class", "provision_student_access", "发放或重置学生口令"),
      new Rule("account", "class", "issue_student_access", "发放学生口令"),
      new Rule("account", "class", "reset_student_access", "重置学生口令"),
      new Rule("account", "assessment_access_batch", "download_student_credentials", "下载学生口令发放表"),
      new Rule("term", "term", "apply_term_rollover", "执行学期结转"),
      new Rule("term", "term", "schedule_periods", "修改作息时间"),
      new Rule("term", "class", "handover_timetable", "交接班级课表"),
      new Rule("term", "course", "create_course", "新增学科"),
      new Rule("term", "course", "rename_course", "学科改名"),
      new Rule("term", "course", "archive_course", "归档学科"),
      new Rule("term", "course", "restore_course", "恢复学科"),
      new Rule("exam", "assessment_publication", "publish_assessment", "发布练习或考试"),
      new Rule("exam", "assessment_publication", "close_assessment", "结束练习或考试"),
      new Rule("exam", "assessment_publication", "release_exam_scores", "开放考试成绩"),
      new Rule("exam", "assessment_publication", "release_exam_review", "开放考试答案与解析"),
      new Rule("exam", "assessment_publication", "verify_exam_grades", "确认考试成绩"),
      new Rule("exam", "assessment_publication", "adjust_exam_question_award", "调整考试题目计分"),
      new Rule("exam", "assessment_publication", "adjust_exam_question_exclude", "剔除考试题目计分"),
      new Rule("exam", "assessment_publication", "revise_assessment_paper", "修改已发布试卷"),
      new Rule("exam", "assessment_publication", "update_practice_feedback", "修改练习反馈设置"),
      new Rule("system", "database", "backup", "手动创建备份"));

  private final Database database;
  private final AccessControl access;

  OperationAuditService(Database database, AccessControl access) {
    this.database = database;
    this.access = access;
  }

  public record Page(List<Operation> rows, String nextBeforeId, List<DailyCount> dailyCounts) {}

  public record DailyCount(String date, long count) {}

  public record Operation(String id, String actor, String category, String action, String target,
      List<String> previousClasses, List<String> affectedClasses, Integer affectedCount,
      String occurredAt, String result) {}

  private record Rule(String category, String entity, String action, String label) {}

  private record ScopedRow(Map<String, Object> values, List<Long> previousClasses,
      List<Long> affectedClasses, Integer affectedCount) {}

  public Page list(String category, int days, String beforeId) {
    access.administrator();
    Long cursor = beforeId == null ? null : positiveId(beforeId);
    if (!CATEGORIES.contains(category) || !VALID_DAYS.contains(days) || (cursor == null && beforeId != null))
      throw new BusinessException(HttpStatus.BAD_REQUEST, "记录筛选条件无效");

    List<Rule> rules = RULES.stream().filter(rule ->
        "all".equals(category) || rule.category().equals(category)).toList();
    LocalDate firstDate = LocalDate.now(BEIJING).minusDays(days - 1L);
    LocalDateTime startUtc = firstDate.atStartOfDay(BEIJING).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    List<Object> ruleParameters = new ArrayList<>();
    for (Rule rule : rules) {
      ruleParameters.add(rule.entity());
      ruleParameters.add(rule.action());
    }
    List<Object> parameters = new ArrayList<>();
    parameters.add(startUtc);
    if (cursor != null) parameters.add(cursor);
    parameters.addAll(ruleParameters);
    String allowed = String.join(" OR ", Collections.nCopies(rules.size(),
        "(BINARY a.entity_type = ? AND BINARY a.action = ?)"));
    var rawRows = database.list("""
        SELECT a.id, a.entity_type, a.action, a.entity_id, a.occurred_at,
               actor.display_name AS actor_name,
               COALESCE(account_target.display_name, class_target.name, term_target.name, course_target.name, pub.title) AS target_name,
               COALESCE(class_target.id, pub.class_id, batch.class_id) AS direct_class_id,
               JSON_EXTRACT(a.safe_metadata, '$.previousClassIds') AS previous_classes,
               JSON_EXTRACT(a.safe_metadata, '$.classIds') AS affected_classes,
               JSON_EXTRACT(a.safe_metadata, '$.affectedCount') AS affected_count
        FROM audit_logs a
        LEFT JOIN users actor ON actor.id = a.actor_id
        LEFT JOIN users account_target ON a.entity_type = 'account' AND account_target.id = a.entity_id
        LEFT JOIN classes class_target ON a.entity_type = 'class' AND class_target.id = a.entity_id
        LEFT JOIN terms term_target ON a.entity_type = 'term' AND term_target.id = a.entity_id
        LEFT JOIN courses course_target ON a.entity_type = 'course' AND course_target.id = a.entity_id
        LEFT JOIN assessment_publications pub ON a.entity_type = 'assessment_publication' AND pub.id = a.entity_id
        LEFT JOIN assessment_access_batches batch ON a.entity_type = 'assessment_access_batch' AND batch.id = a.entity_id
        WHERE a.occurred_at >= ?
        """ + (cursor == null ? "" : " AND a.id < ? ")
        + " AND (" + allowed + ") ORDER BY a.id DESC LIMIT " + (PAGE_SIZE + 1), parameters.toArray());

    List<ScopedRow> rows = rawRows.stream().limit(PAGE_SIZE).map(row -> {
      var previous = classIds(row.get("previous_classes"));
      var affected = new LinkedHashSet<>(classIds(row.get("affected_classes")));
      Long directClass = positiveId(row.get("direct_class_id"));
      if (directClass != null) affected.add(directClass);
      Long count = positiveId(row.get("affected_count"));
      return new ScopedRow(row, previous, List.copyOf(affected),
          count != null && count <= Integer.MAX_VALUE ? count.intValue() : null);
    }).toList();
    var allClasses = new LinkedHashSet<Long>();
    rows.forEach(row -> {
      allClasses.addAll(row.previousClasses());
      allClasses.addAll(row.affectedClasses());
    });
    var names = loadClassNames(allClasses);
    Map<String, Rule> ruleByKey = rules.stream().collect(Collectors.toMap(
        rule -> rule.entity() + ":" + rule.action(), rule -> rule));
    var operations = rows.stream().map(scoped -> {
      var row = scoped.values();
      Rule rule = ruleByKey.get(row.get("entity_type") + ":" + row.get("action"));
      return new Operation((String) row.get("id"), (String) row.get("actor_name"), rule.category(),
          rule.label(), targetName(rule.entity(), row), classNames(scoped.previousClasses(), names),
          classNames(scoped.affectedClasses(), names), scoped.affectedCount(),
          (String) row.get("occurred_at"), "success");
    }).toList();
    var dailyCounts = cursor == null ? dailyCounts(firstDate, days, startUtc, allowed, ruleParameters) : null;
    return new Page(operations, rawRows.size() > PAGE_SIZE ? operations.get(PAGE_SIZE - 1).id() : null, dailyCounts);
  }

  private List<DailyCount> dailyCounts(LocalDate firstDate, int days, LocalDateTime startUtc,
      String allowed, List<Object> ruleParameters) {
    List<Object> parameters = new ArrayList<>();
    parameters.add(startUtc);
    parameters.addAll(ruleParameters);
    Map<String, Long> counts = new HashMap<>();
    for (var row : database.list("""
        SELECT DATE_FORMAT(TIMESTAMPADD(HOUR, 8, a.occurred_at), '%Y-%m-%d') AS local_day,
               COUNT(*) AS event_count
        FROM audit_logs a
        WHERE a.occurred_at >= ? AND (
        """ + allowed + ") GROUP BY local_day", parameters.toArray())) {
      counts.put((String) row.get("local_day"), ((Number) row.get("event_count")).longValue());
    }
    var result = new ArrayList<DailyCount>(days);
    for (int offset = 0; offset < days; offset++) {
      String date = firstDate.plusDays(offset).toString();
      result.add(new DailyCount(date, counts.getOrDefault(date, 0L)));
    }
    return result;
  }

  private List<Long> classIds(Object json) {
    if (json == null || json.toString().length() > 6000) return List.of();
    Object values = database.parse(json.toString());
    if (!(values instanceof Collection<?> list)) return List.of();
    return list.stream().limit(MAX_CLASSES).map(OperationAuditService::positiveId)
        .filter(Objects::nonNull).distinct().toList();
  }

  private Map<Long, String> loadClassNames(Set<Long> ids) {
    if (ids.isEmpty()) return Map.of();
    var classRows = database.list("SELECT id, name FROM classes WHERE id IN ("
        + String.join(",", Collections.nCopies(ids.size(), "?")) + ")", ids.toArray());
    var names = new HashMap<Long, String>();
    for (var row : classRows) names.put(positiveId(row.get("id")), (String) row.get("name"));
    return names;
  }

  private static List<String> classNames(List<Long> ids, Map<Long, String> names) {
    return ids.stream().map(id -> names.getOrDefault(id, "班级 #" + id)).toList();
  }

  private static String targetName(String entity, Map<String, Object> row) {
    if (row.get("target_name") instanceof String name && !name.isBlank()) return name;
    String kind = switch (entity) {
      case "database" -> "系统数据库";
      case "account" -> "教师账号";
      case "class" -> "班级";
      case "term" -> "学期";
      case "course" -> "学科";
      case "assessment_access_batch" -> "发放批次";
      default -> "测评任务";
    };
    return "database".equals(entity) || row.get("entity_id") == null
        ? kind : kind + " #" + row.get("entity_id");
  }

  private static Long positiveId(Object value) {
    if (value == null || !value.toString().matches("[1-9][0-9]{0,18}")) return null;
    try {
      return Long.valueOf(value.toString());
    } catch (NumberFormatException invalid) {
      return null;
    }
  }
}
