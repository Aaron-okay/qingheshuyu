package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import java.util.Map;

/** Percentage of the maximum score required to enter each grade band. */
public record GradeThresholds(int pass, int excellent, int top) {
  static final GradeThresholds DEFAULT = new GradeThresholds(60, 80, 100);

  public GradeThresholds {
    if (pass < 1 || pass >= excellent || excellent >= top || top > 100)
      throw new BusinessException("成绩分档须满足：1% ≤ 及格线 < 优秀线 < 满分档线 ≤ 100%");
  }

  static GradeThresholds fromRequest(Map<String, Object> body) {
    return body.containsKey("gradeThresholds") ? parse(body.get("gradeThresholds")) : DEFAULT;
  }

  static GradeThresholds fromStorage(Database database, Object value) {
    return value == null ? DEFAULT : parse(database.parse(value.toString()));
  }

  private static GradeThresholds parse(Object value) {
    if (!(value instanceof Map<?, ?> fields)) throw new BusinessException("请填写有效的成绩分档");
    return new GradeThresholds(percent(fields.get("pass")), percent(fields.get("excellent")), percent(fields.get("top")));
  }

  private static int percent(Object raw) {
    if (!(raw instanceof Number value) || value.doubleValue() != value.intValue()
        || value.intValue() < 1 || value.intValue() > 100) {
      throw new BusinessException("成绩分档须填写 1～100 的整数百分比");
    }
    return value.intValue();
  }
}
