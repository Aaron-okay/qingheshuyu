package cn.labmanager.catalog;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TermRolloverService {
  private final Database database;
  private final AccessControl access;

  TermRolloverService(Database database, AccessControl access) {
    this.database = database;
    this.access = access;
  }

  public record Student(String id, String name, String studentNo, String classNumber,
      String status, String targetClass) {}

  public record SourceClass(String id, String code, String name, String grade,
      String existingClass, List<Student> students) {}

  public record Room(String id, String name, String layoutVersion) {}

  public record Preview(String sourceName, String targetName, List<SourceClass> classes,
      List<Room> sharedRooms, String signature) {}

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Preview preview(Map<String, Object> body) {
    access.administrator();
    return build(id(body.get("sourceTermId")), id(body.get("targetTermId")));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Map<String, Object> apply(Map<String, Object> body) {
    access.administrator();
    long source = id(body.get("sourceTermId")), target = id(body.get("targetTermId"));
    if (source == target) throw new BusinessException("源学期和目标学期不能相同");
    if (!(body.get("classIds") instanceof List<?> selected) || selected.isEmpty()
        || selected.size() > 200 || !(body.get("copyStudents") instanceof Boolean copyStudents))
      throw new BusinessException("请选择要结转的班级，并确认是否复制名单");
    Set<String> selectedIds = new LinkedHashSet<>();
    for (Object selectedClass : selected) {
      if (!selectedIds.add(Long.toString(id(selectedClass)))) throw new BusinessException("班级重复");
    }
    database.list("SELECT id FROM terms WHERE id IN (?,?) ORDER BY id FOR UPDATE", source, target);
    database.list("SELECT id FROM classes WHERE term_id IN (?,?) ORDER BY id FOR UPDATE", source, target);
    var preview = build(source, target);
    if (!preview.signature().equals(text(body, "signature", 64)))
      throw new BusinessException(HttpStatus.CONFLICT, "名单或学期数据已变动，请重新预览后再结转");
    var classes = preview.classes().stream().filter(row -> selectedIds.contains(row.id())).toList();
    if (classes.size() != selectedIds.size() || classes.stream().anyMatch(row -> row.existingClass() != null))
      throw new BusinessException("选择中含有已存在的班级，请取消勾选后重试");
    int students = 0;
    int skipped = 0;
    var createdClassIds = new ArrayList<String>();
    for (var sourceClass : classes) {
      long classId = database.insert("classes", fields("term_id", target, "code", sourceClass.code(),
          "name", sourceClass.name(), "grade", sourceClass.grade(), "status", "active"));
      createdClassIds.add(Long.toString(classId));
      if (!copyStudents) continue;
      for (var student : sourceClass.students()) {
        if (!"ready".equals(student.status())) {
          skipped++;
          continue;
        }
        database.execute("""
            INSERT INTO class_enrollments(class_id,term_id,student_id,class_number,joined_at)
            VALUES(?,?,?,?,UTC_TIMESTAMP(3))
            """, classId, target, Long.parseLong(student.id()), student.classNumber());
        students++;
      }
    }
    access.audit("apply_term_rollover", "term", target,
        new AccessControl.AuditScope(List.of(), createdClassIds, students));
    return fields("classes", classes.size(), "students", students, "skipped", skipped);
  }

  private Preview build(long source, long target) {
    if (source == target) throw new BusinessException("源学期和目标学期不能相同");
    var from = database.one("SELECT name,ends_on,status FROM terms WHERE id=?", source);
    var to = database.one("SELECT name,starts_on,status FROM terms WHERE id=?", target);
    if (!"active".equals(to.get("status"))
        || to.get("starts_on").toString().compareTo(from.get("ends_on").toString()) <= 0)
      throw new BusinessException("请选择在源学期结束后开始、且启用的目标学期");
    var sourceClasses = database.list("""
        SELECT id,code,name,grade FROM classes
        WHERE term_id=? AND status='active' ORDER BY code,id
        """, source);
    var existingClasses = database.list(
        "SELECT id,code,name FROM classes WHERE term_id=? ORDER BY id", target);
    Map<String, String> targetEnrollment = new HashMap<>();
    for (var row : database.list("""
        SELECT e.student_id,c.name FROM class_enrollments e
        JOIN classes c ON c.id=e.class_id WHERE e.term_id=? AND e.left_at IS NULL
        ORDER BY e.id
        """, target)) targetEnrollment.put(Objects.toString(row.get("student_id")), Objects.toString(row.get("name")));
    Map<String, List<Student>> rosters = new HashMap<>();
    for (var row : database.list("""
        SELECT e.class_id,s.id,s.name,s.student_no,s.status,e.class_number
        FROM class_enrollments e JOIN classes c ON c.id=e.class_id JOIN students s ON s.id=e.student_id
        WHERE e.term_id=? AND e.left_at IS NULL AND c.status='active'
        ORDER BY e.class_id,CAST(e.class_number AS UNSIGNED),s.student_no,s.id
        """, source)) {
      String studentId = Objects.toString(row.get("id"));
      String targetClass = targetEnrollment.get(studentId);
      String status = !"active".equals(row.get("status")) ? "inactive" : targetClass == null ? "ready" : "enrolled";
      rosters.computeIfAbsent(Objects.toString(row.get("class_id")), ignored -> new ArrayList<>())
          .add(new Student(studentId, Objects.toString(row.get("name")), Objects.toString(row.get("student_no")),
              Objects.toString(row.get("class_number"), null), status, targetClass));
    }
    var classes = sourceClasses.stream().map(row -> {
      String classId = Objects.toString(row.get("id")), code = Objects.toString(row.get("code"));
      String name = Objects.toString(row.get("name"));
      String existing = existingClasses.stream().filter(entry -> code.equalsIgnoreCase(Objects.toString(entry.get("code")))
              || name.equalsIgnoreCase(Objects.toString(entry.get("name"))))
          .map(entry -> Objects.toString(entry.get("name"))).findFirst().orElse(null);
      return new SourceClass(classId, code, name, Objects.toString(row.get("grade"), null),
          existing, rosters.getOrDefault(classId, List.of()));
    }).toList();
    var rooms = database.list("""
        SELECT r.id,r.name,(SELECT MAX(v.version) FROM room_layout_versions v
          WHERE v.room_id=r.id AND v.status='published') layout_version
        FROM rooms r WHERE r.kind='lab' AND r.status='active' ORDER BY r.name,r.id
        """).stream().map(row -> new Room(Objects.toString(row.get("id")),
            Objects.toString(row.get("name")), Objects.toString(row.get("layout_version"), null))).toList();
    try {
      var digest = MessageDigest.getInstance("SHA-256").digest(
          database.json(List.of(source, target, from, to, classes, rooms)).getBytes(StandardCharsets.UTF_8));
      return new Preview(Objects.toString(from.get("name")), Objects.toString(to.get("name")),
          classes, rooms, HexFormat.of().formatHex(digest));
    } catch (java.security.NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
