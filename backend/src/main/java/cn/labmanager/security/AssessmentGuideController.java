package cn.labmanager.security;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/preferences/assessment-guide")
public class AssessmentGuideController {
  private final Database database;
  private final AccessControl access;

  public AssessmentGuideController(Database database, AccessControl access) {
    this.database = database;
    this.access = access;
  }

  public record Progress(
      @NotBlank @Pattern(regexp = "template|import|publish|review|completed|dismissed") String step,
      @NotBlank @Pattern(regexp = "unassigned|[1-9][0-9]{0,18}") String courseId) {}

  @GetMapping
  public ResponseEntity<Progress> get() {
    var user = teacher();
    var rows = database.list("""
        SELECT JSON_UNQUOTE(JSON_EXTRACT(`value`, '$.step')) AS step,
               JSON_UNQUOTE(JSON_EXTRACT(`value`, '$.courseId')) AS course_id
        FROM system_settings WHERE setting_key=?
        """, key(user));
    var progress = rows.isEmpty() ? initialProgress(user)
        : new Progress((String) rows.get(0).get("step"), (String) rows.get(0).get("course_id"));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(progress);
  }

  @PutMapping
  public ResponseEntity<Progress> save(@Valid @RequestBody Progress progress) {
    var user = teacher();
    database.execute("""
        INSERT INTO system_settings (setting_key,`value`,updated_by) VALUES (?,?,?)
        ON DUPLICATE KEY UPDATE `value`=VALUES(`value`),version=version+1,updated_by=VALUES(updated_by)
        """, key(user), database.json(Map.of("step", progress.step(), "courseId", progress.courseId())), user.id());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(progress);
  }

  private CurrentUser teacher() {
    var user = access.user();
    if (!"teacher".equals(user.role()))
      throw new BusinessException(HttpStatus.FORBIDDEN, "该引导适用于教师账号");
    return user;
  }

  private Progress initialProgress(CurrentUser teacher) {
    // Do not automatically show onboarding to teachers who already publish assessments.
    boolean hasPublished = !database.list(
        "SELECT 1 FROM assessment_publications WHERE owner_id=? LIMIT 1", teacher.id()).isEmpty();
    return new Progress(hasPublished ? "completed" : "template", "unassigned");
  }

  private static String key(CurrentUser user) {
    return "user.assessment-guide.v1." + user.id();
  }
}
