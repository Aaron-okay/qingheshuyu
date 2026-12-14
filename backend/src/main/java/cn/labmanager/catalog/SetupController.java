package cn.labmanager.catalog;

import static cn.labmanager.common.Values.*;

import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/setup")
public class SetupController {
    private final Database database;
    private final AccessControl access;

    public SetupController(Database database, AccessControl access) {
        this.database = database;
        this.access = access;
    }

    @GetMapping("/progress")
    @Transactional(readOnly = true)
    public Map<String, Object> progress(@RequestParam(required = false) Long termId) {
        access.administrator();
        if (termId != null)
            database.one("SELECT id FROM terms WHERE id=? AND status='active'", termId);
        long selectedTermId = termId == null ? 0 : termId;
        long classCount =
                database.count(
                        "SELECT COUNT(*) FROM classes WHERE term_id=? AND status='active'",
                        selectedTermId);
        long classesWithStudents =
                database.count(
                        "SELECT COUNT(*) FROM classes c WHERE c.term_id=? AND c.status='active' AND"
                            + " EXISTS (SELECT 1 FROM class_enrollments e JOIN students s ON"
                            + " s.id=e.student_id WHERE e.class_id=c.id AND e.left_at IS NULL AND"
                            + " s.status='active')",
                        selectedTermId);
        long courseCount = database.count("SELECT COUNT(*) FROM courses WHERE status='active'");
        long teacherCount = database.count("SELECT COUNT(*) FROM users WHERE role='teacher' AND status='active'");
        long readyTeachers = database.count(
                """
SELECT COUNT(*) FROM users u WHERE u.role='teacher' AND u.status='active'
AND EXISTS (SELECT 1 FROM teacher_classes tc JOIN classes c ON c.id=tc.class_id
  WHERE tc.user_id=u.id AND c.term_id=? AND c.status='active')
AND EXISTS (SELECT 1 FROM teacher_question_courses tq JOIN courses c ON c.id=tq.course_id
  WHERE tq.user_id=u.id AND c.status='active')
""",
                selectedTermId);
        long labCount =
                database.count("SELECT COUNT(*) FROM rooms WHERE status='active' AND kind='lab'");
        long classroomCount =
                database.count(
                        "SELECT COUNT(*) FROM rooms WHERE status='active' AND kind='classroom'");
        long labsWithLayouts =
                database.count(
                        """
SELECT COUNT(*) FROM rooms r WHERE r.status='active' AND r.kind='lab'
AND EXISTS (SELECT 1 FROM room_layout_versions v JOIN layout_items i ON i.layout_version_id=v.id
  WHERE v.room_id=r.id AND v.status='published' AND i.kind='seat' AND i.usable=1
  AND v.version=(SELECT MAX(v2.version) FROM room_layout_versions v2 WHERE v2.room_id=r.id AND v2.status='published'))
""");
        long classesWithSeating =
                database.count(
                        """
SELECT COUNT(*) FROM classes c WHERE c.term_id=? AND c.status='active'
AND EXISTS (SELECT 1 FROM seating_plans p JOIN room_layout_versions v ON v.id=p.layout_version_id
  JOIN rooms r ON r.id=v.room_id AND r.status='active' AND r.kind='lab'
  WHERE p.class_id=c.id AND p.status='published' AND v.status='published'
  AND v.version=(SELECT MAX(v2.version) FROM room_layout_versions v2 WHERE v2.room_id=v.room_id AND v2.status='published')
  AND p.version=(SELECT MAX(p2.version) FROM seating_plans p2 WHERE p2.class_id=c.id AND p2.layout_version_id=v.id AND p2.status<>'archived')
  AND EXISTS (SELECT 1 FROM seating_assignments a JOIN class_enrollments e ON e.student_id=a.student_id AND e.left_at IS NULL
    JOIN students s ON s.id=e.student_id AND s.status='active' WHERE a.plan_id=p.id AND e.class_id=c.id)
  AND NOT EXISTS (SELECT 1 FROM class_enrollments e JOIN students s ON s.id=e.student_id
    WHERE e.class_id=c.id AND e.left_at IS NULL AND s.status='active'
    AND NOT EXISTS (SELECT 1 FROM seating_assignments a WHERE a.plan_id=p.id AND a.student_id=e.student_id)))
""",
                        selectedTermId);
        long classesWithTimetable =
                database.count(
                        """
SELECT COUNT(*) FROM classes c WHERE c.term_id=? AND c.status='active'
AND EXISTS (SELECT 1 FROM timetable_entries e JOIN timetable_versions v ON v.id=e.version_id
  WHERE e.class_id=c.id AND v.status='published'
  AND v.version=(SELECT MAX(v2.version) FROM timetable_versions v2 WHERE v2.term_id=c.term_id AND v2.status='published'))
""",
                        selectedTermId);
        boolean hasPeriods =
                database.count("SELECT COUNT(*) FROM time_periods WHERE term_id=?", selectedTermId)
                        > 0;
        List<Map<String, Object>> steps =
                List.of(
                        step(
                                "term",
                                "设置学期与节次",
                                selectedTermId > 0 && hasPeriods,
                                selectedTermId > 0 ? "已选择学期，可检查每天的上课时间" : "先创建本学期，系统会提供默认节次"),
                        step("subjects", "增设学科", courseCount > 0, "已启用 " + courseCount + " 门学科"),
                        step("classes", "建立班级", classCount > 0, "本学期已建立 " + classCount + " 个班级"),
                        step("teachers", "增设教师与授权", readyTeachers > 0,
                                readyTeachers + " 位教师已分配本学期班级和学科 · 全校 " + teacherCount + " 位启用教师"),
                        step(
                                "students",
                                "导入学生名单",
                                classCount > 0 && classesWithStudents == classCount,
                                classesWithStudents + " / " + classCount + " 个班级已有学生名单"),
                        step(
                                "resources",
                                "设置教学地点",
                                labCount > 0 && classroomCount > 0,
                                labCount
                                        + " 间机房 · "
                                        + classroomCount
                                        + " 间普通教室"),
                        step(
                                "layout",
                                "选择机房布局",
                                labCount > 0 && labsWithLayouts == labCount,
                                labsWithLayouts + " / " + labCount + " 间机房已有可用座位布局"),
                        step(
                                "seating",
                                "编排学生座位",
                                classCount > 0 && classesWithSeating == classCount,
                                classesWithSeating + " / " + classCount + " 个班级已发布完整座位安排"),
                        step(
                                "timetable",
                                "导入学期课表",
                                classCount > 0 && classesWithTimetable == classCount,
                                classesWithTimetable + " / " + classCount + " 个班级已有学期课表"));
        long completed =
                steps.stream().filter(step -> Boolean.TRUE.equals(step.get("complete"))).count();
        return fields(
                "steps",
                steps,
                "completed",
                completed,
                "total",
                steps.size(),
                "complete",
                completed == steps.size());
    }

    private Map<String, Object> step(String key, String title, boolean complete, String detail) {
        return fields("key", key, "title", title, "complete", complete, "detail", detail);
    }
}
