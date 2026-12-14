package cn.labmanager.assessment;

import static cn.labmanager.common.Values.optionalId;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.CurrentUser;
import java.util.Map;
import org.springframework.http.HttpStatus;

final class QuestionSharing {
  private QuestionSharing() {}

  record Setting(Long courseId, boolean shared) {}

  static String grantFilter(CurrentUser actor, String courseColumn) {
    return actor.role().equals("admin") ? "1=1" : courseColumn
        + " IN (SELECT course_id FROM teacher_question_courses WHERE user_id=" + actor.id() + ")";
  }

  static String sharedFilter(CurrentUser actor, String prefix) {
    return "(" + prefix + "shared_to_course=1 AND "
        + grantFilter(actor, prefix + "course_id") + " AND " + prefix
        + "course_id IN (SELECT id FROM courses WHERE status='active'))";
  }

  static Setting setting(Database database, CurrentUser actor, Map<String, Object> request,
                         Map<String, Object> existing) {
    Long courseId = optionalId(request.containsKey("courseId") ? request.get("courseId") :
        existing == null ? null : existing.get("course_id"));
    if (request.containsKey("shared") && !(request.get("shared") instanceof Boolean))
      throw new BusinessException("请选择题目是否共享");
    boolean shared = request.containsKey("shared") ? Boolean.TRUE.equals(request.get("shared")) :
        existing != null && existing.get("shared_to_course") instanceof Number value && value.intValue() == 1;
    if (shared && courseId == null) throw new BusinessException("共享前请先选择科目");
    if (courseId != null && database.count(
        "SELECT COUNT(*) FROM courses WHERE id=? AND status='active' AND " + grantFilter(actor, "id"),
        courseId) == 0) {
      boolean unchanged = existing != null && courseId.toString().equals(existing.get("course_id"));
      if (!unchanged || shared)
        throw new BusinessException(HttpStatus.FORBIDDEN, "没有该科目的题库权限，请联系管理员");
    }
    return new Setting(courseId, shared);
  }
}
