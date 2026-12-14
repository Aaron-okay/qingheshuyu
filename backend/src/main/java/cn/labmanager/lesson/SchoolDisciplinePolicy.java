package cn.labmanager.lesson;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class SchoolDisciplinePolicy {
  private static final String SETTING_KEY = "school.discipline.next-class";
  private final Database database;
  private final AccessControl access;

  public SchoolDisciplinePolicy(Database database, AccessControl access) {
    this.database = database;
    this.access = access;
  }

  static boolean classroomRequired(Database database) {
    return database.count(
        "SELECT COUNT(*) FROM system_settings WHERE setting_key=? AND"
            + " JSON_UNQUOTE(JSON_EXTRACT(value,'$.moveToClassroom'))='false'", SETTING_KEY) == 0;
  }

  public Map<String, Boolean> current() {
    access.user();
    return Map.of("moveToClassroom", classroomRequired(database));
  }

  @Transactional
  public void change(Map<String, Object> body) {
    access.administrator();
    if (!(body.get("moveToClassroom") instanceof Boolean move))
      throw new BusinessException("请选择纪律未通过时的处理规则");
    database.execute("INSERT INTO system_settings(setting_key,value,updated_by) VALUES(?,?,?)"
            + " ON DUPLICATE KEY UPDATE value=VALUES(value),updated_by=VALUES(updated_by),version=version+1",
        SETTING_KEY, database.json(Map.of("moveToClassroom", move)), access.user().id());
    access.audit("update_discipline_policy", "system_settings", 0);
  }
}
