package cn.labmanager.security;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import java.util.Collection;
import java.util.List;
import java.util.Map;

@Component
public class AccessControl {
  private final Database database;

  public AccessControl(Database database) {
    this.database = database;
  }

  public CurrentUser user() {
    Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    if (!(principal instanceof CurrentUser user))
      throw new BusinessException(HttpStatus.UNAUTHORIZED, "请先登录");
    var account =
        database.one(
            "SELECT display_name,role,status,can_manage_support,must_change_password FROM users WHERE id=?",
            user.id());
    if (!account.get("status").equals("active"))
      throw new BusinessException(HttpStatus.UNAUTHORIZED, "账号已停用，请重新登录");
    if (account.get("role").equals("student")
        && database.count(
                "SELECT COUNT(*) FROM users u JOIN students s ON s.id=u.student_id WHERE u.id=? AND"
                    + " s.status='active'",
                user.id())
            == 0) throw new BusinessException(HttpStatus.UNAUTHORIZED, "学生账号已停用");
    boolean mustChangePassword = account.get("must_change_password") instanceof Number pending
        && pending.intValue() == 1;
    if (mustChangePassword != user.mustChangePassword())
      throw new BusinessException(HttpStatus.UNAUTHORIZED, "密码已变更，请重新登录");
    return new CurrentUser(
        user.id(),
        user.username(),
        account.get("display_name").toString(),
        account.get("role").toString(),
        ((Number) account.get("can_manage_support")).intValue() == 1,
        mustChangePassword);
  }

  public void administrator() {
    if (!user().role().equals("admin")) forbidden();
  }

  public void classAccess(long classId) {
    if (database.count("SELECT COUNT(*) FROM classes WHERE id=? AND status='active'", classId) == 0)
      throw new BusinessException("班级不存在或已停用");
    CurrentUser user = user();
    if (!user.role().equals("admin")
        && database.count(
                "SELECT COUNT(*) FROM teacher_classes WHERE class_id=? AND" + " user_id=?",
                classId,
                user.id())
            == 0) forbidden();
  }

  public void support(long classId) {
    classAccess(classId);
    CurrentUser user = user();
    if (!user.canManageSupport()) forbidden();
    if (!user.role().equals("admin")
        && database.count(
                "SELECT COUNT(*) FROM teacher_classes WHERE class_id=? AND"
                    + " user_id=? AND can_manage_support=1",
                classId,
                user.id())
            == 0) forbidden();
  }

  public String classFilter(String classColumn) {
    if (!classColumn.matches("[a-z_]+\\.[a-z_]+")) throw new IllegalArgumentException();
    return user().role().equals("admin")
        ? "1=1"
        : classColumn
            + " IN (SELECT class_id FROM teacher_classes WHERE user_id="
            + user().id()
            + ")";
  }

  public void audit(String action, String entityType, long entityId) {
    audit(action, entityType, entityId, null);
  }

  public record AuditScope(Collection<String> previousClassIds, Collection<String> classIds, Integer count) {}

  public void audit(String action, String entityType, long entityId, AuditScope scope) {
    String metadata = scope == null ? "{}" : database.json(Map.of(
        "previousClassIds", auditClassIds(scope.previousClassIds()),
        "classIds", auditClassIds(scope.classIds()),
        "affectedCount", scope.count() == null ? -1 : scope.count()));
    database.execute(
        "INSERT INTO"
            + " audit_logs(actor_id,action,entity_type,entity_id,request_id,safe_metadata,occurred_at)"
            + " VALUES(?,?,?,?,?,?,UTC_TIMESTAMP(3))",
        user().id(),
        action,
        entityType,
        entityId,
        java.util.UUID.randomUUID().toString(),
        metadata);
  }

  private static List<String> auditClassIds(Collection<String> values) {
    return values == null ? List.of()
        : values.stream().filter(value -> value != null && value.matches("[1-9][0-9]{0,18}"))
            .distinct().sorted().limit(200).toList();
  }

  private void forbidden() {
    throw new BusinessException(HttpStatus.FORBIDDEN, "当前账号没有此操作权限");
  }
}
