package cn.labmanager.catalog;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import org.springframework.http.HttpStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
public class CatalogService {
    private final Database database;
    private final AccessControl access;
    private final StudentNumberService studentNumbers;

    public CatalogService(
            Database database, AccessControl access, StudentNumberService studentNumbers) {
        this.database = database;
        this.access = access;
        this.studentNumbers = studentNumbers;
    }

    public Map<String, Object> catalogs() {
        return fields(
                "terms",
                database.list(
                        "SELECT id,code,name,starts_on,ends_on,first_week_monday,status FROM terms"
                                + " WHERE status<>'archived' ORDER BY starts_on DESC"),
                "classes",
                database.list(
                        "SELECT c.id,c.term_id,c.code,c.name,c.grade,(SELECT COUNT(*) FROM"
                            + " class_enrollments e WHERE e.class_id=c.id AND e.left_at IS NULL)"
                            + " student_count FROM classes c WHERE c.status='active' AND "
                                + access.classFilter("c.id")
                                + " ORDER BY c.term_id DESC,c.code"),
                "courses",
                database.list("SELECT id,code,name FROM courses WHERE status='active' ORDER BY id"),
                "rooms",
                database.list(
                        "SELECT id,code,name,kind,location FROM rooms WHERE status='active' ORDER"
                                + " BY kind,id"),
                "periods",
                database.list(
                        "SELECT id,term_id,period_no,label,starts_at,ends_at FROM time_periods"
                                + " ORDER BY term_id,period_no"));
    }

    @Transactional
    public long term(Map<String, Object> body) {
        access.administrator();
        LocalDate startsOn = LocalDate.parse(text(body, "startsOn", 10));
        LocalDate endsOn = LocalDate.parse(text(body, "endsOn", 10));
        LocalDate firstMonday = LocalDate.parse(text(body, "firstWeekMonday", 10));
        if (endsOn.isBefore(startsOn)
                || java.time.temporal.ChronoUnit.DAYS.between(startsOn, endsOn) > 366
                || firstMonday.getDayOfWeek() != DayOfWeek.MONDAY
                || startsOn.isBefore(firstMonday)
                || startsOn.isAfter(firstMonday.plusDays(6)))
            throw new BusinessException("学期日期应在一年内，第一周周一必须覆盖学期开始日期");
        long termId =
                database.insert(
                        "terms",
                        fields(
                                "code",
                                catalogCode(body, "TERM"),
                                "name",
                                text(body, "name", 80),
                                "starts_on",
                                startsOn,
                                "ends_on",
                                endsOn,
                                "first_week_monday",
                                firstMonday,
                                "status",
                                "active"));
        String[] times = {"08:00", "08:55", "10:00", "10:55", "14:00", "14:55", "16:00", "16:55"};
        for (int i = 0; i < times.length; i++) {
            LocalTime start = LocalTime.parse(times[i]);
            database.insert(
                    "time_periods",
                    fields(
                            "term_id",
                            termId,
                            "period_no",
                            i + 1,
                            "label",
                            "第 " + (i + 1) + " 节",
                            "starts_at",
                            start,
                            "ends_at",
                            start.plusMinutes(45)));
        }
        access.audit("create", "term", termId);
        return termId;
    }

    @Transactional
    public long schoolClass(Map<String, Object> body) {
        access.administrator();
        long termId = id(body.get("termId"));
        database.one("SELECT id FROM terms WHERE id=? AND status='active' FOR UPDATE", termId);
        String name = text(body, "name", 80);
        if (optionalText(body, "code", 40) == null
                && database.count(
                                "SELECT COUNT(*) FROM classes WHERE term_id=? AND name=? AND"
                                        + " status='active'",
                                termId,
                                name)
                        > 0) throw new BusinessException("本学期已有同名班级，请使用已有班级；确需区分时可填写自定义编码");
        long classId =
                database.insert(
                        "classes",
                        fields(
                                "term_id",
                                termId,
                                "code",
                                catalogCode(body, "CLASS"),
                                "name",
                                name,
                                "grade",
                                optionalText(body, "grade", 40)));
        access.audit("create", "class", classId);
        return classId;
    }

    @Transactional
    public long course(Map<String, Object> body) {
        access.administrator();
        String name = text(body, "name", 80);
        ensureCourseName(name, 0);
        long courseId = database.insert(
                "courses",
                fields("code", catalogCode(body, "COURSE"), "name", name));
        access.audit("create_course", "course", courseId);
        return courseId;
    }

    public List<Map<String, Object>> courses() {
        access.administrator();
        return database.list("""
                SELECT c.id, c.code, c.name, c.status,
                    (SELECT COUNT(*) FROM teacher_question_courses tc JOIN users u ON u.id=tc.user_id
                      WHERE tc.course_id=c.id AND u.role='teacher') AS teacher_count,
                    (SELECT COUNT(*) FROM assessment_bank_questions q
                      WHERE q.course_id=c.id AND q.status='active') AS question_count
                FROM courses c ORDER BY (c.status='active') DESC, c.id
                """);
    }

    @Transactional
    public void renameCourse(long courseId, Map<String, Object> body) {
        access.administrator();
        database.one("SELECT id FROM courses WHERE id=? FOR UPDATE", courseId);
        String name = text(body, "name", 80);
        ensureCourseName(name, courseId);
        database.execute("UPDATE courses SET name=? WHERE id=?", name, courseId);
        access.audit("rename_course", "course", courseId);
    }

    @Transactional
    public void archiveCourse(long courseId, boolean restore) {
        access.administrator();
        var row = database.one("SELECT status FROM courses WHERE id=? FOR UPDATE", courseId);
        String target = restore ? "active" : "archived";
        if (target.equals(row.get("status"))) return;
        // Keep the ID and links so archived subjects never break historical schedules or papers.
        database.execute("UPDATE courses SET status=? WHERE id=?", target, courseId);
        access.audit(restore ? "restore_course" : "archive_course", "course", courseId);
    }

    private void ensureCourseName(String name, long excluding) {
        if (database.count("SELECT COUNT(*) FROM courses WHERE name=? AND id<>?", name, excluding) > 0)
            throw new BusinessException(HttpStatus.CONFLICT, "已有同名学科，可编辑或恢复已有学科");
    }

    @Transactional
    public long room(Map<String, Object> body) {
        access.administrator();
        return database.insert(
                "rooms",
                fields(
                        "code",
                        catalogCode(body, "ROOM"),
                        "name",
                        text(body, "name", 80),
                        "kind",
                        choice(body, "kind", "lab", "classroom"),
                        "location",
                        optionalText(body, "location", 120)));
    }

    private String catalogCode(Map<String, Object> body, String prefix) {
        String suppliedCode = optionalText(body, "code", 40);
        return suppliedCode != null
                ? suppliedCode
                : prefix
                        + "-"
                        + UUID.randomUUID()
                                .toString()
                                .replace("-", "")
                                .substring(0, 16)
                                .toUpperCase(Locale.ROOT);
    }

    @Transactional
    public void periods(long termId, List<Map<String, Object>> periods) {
        access.administrator();
        database.one("SELECT id FROM terms WHERE id=? AND status='active' FOR UPDATE", termId);
        if (periods.isEmpty() || periods.size() > 16) throw new BusinessException("每天应设置 1～16 节课");
        Set<Integer> periodNumbers = new HashSet<>();
        Map<Integer, List<LocalTime>> ranges = new HashMap<>();
        for (var existing : database.list("SELECT period_no,starts_at,ends_at FROM time_periods WHERE term_id=?", termId))
            ranges.put(((Number) existing.get("period_no")).intValue(),
                    List.of(LocalTime.parse(existing.get("starts_at").toString()), LocalTime.parse(existing.get("ends_at").toString())));
        Set<String> labels = new HashSet<>();
        for (Map<String, Object> period : periods) {
            int periodNo = integer(period, "periodNo", 1, 16);
            if (!periodNumbers.add(periodNo)) throw new BusinessException("节次不能重复");
            LocalTime start = LocalTime.parse(text(period, "startsAt", 8)),
                    end = LocalTime.parse(text(period, "endsAt", 8));
            if (!end.isAfter(start)) throw new BusinessException("下课时间必须晚于上课时间");
            if (!labels.add(text(period, "label", 40))) throw new BusinessException("节次名称不能重复");
            ranges.put(periodNo, List.of(start, end));
        }
        var byStart = ranges.entrySet().stream()
                .sorted(Comparator.comparing(entry -> entry.getValue().get(0))).toList();
        for (int index = 1; index < byStart.size(); index++) {
            var previous = byStart.get(index - 1);
            var current = byStart.get(index);
            if (current.getValue().get(0).isBefore(previous.getValue().get(1)))
                throw new BusinessException("第 " + previous.getKey() + " 节与第 " + current.getKey() + " 节时间重叠");
        }
        for (Map<String, Object> period : periods) {
            int periodNo = integer(period, "periodNo", 1, 16);
            database.execute(
                    "INSERT INTO time_periods(term_id,period_no,label,starts_at,ends_at)"
                        + " VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE"
                        + " label=VALUES(label),starts_at=VALUES(starts_at),ends_at=VALUES(ends_at)",
                    termId,
                    periodNo,
                    text(period, "label", 40),
                    ranges.get(periodNo).get(0),
                    ranges.get(periodNo).get(1));
        }
        access.audit("schedule_periods", "term", termId);
    }

    public List<Map<String, Object>> students(long classId) {
        access.classAccess(classId);
        return ClassRosterOrder.sort(
                database.list(
                        "SELECT s.id,s.student_no,s.name,e.class_number FROM class_enrollments e"
                                + " JOIN students s ON s.id=e.student_id WHERE e.class_id=? AND"
                                + " e.left_at IS NULL AND s.status='active'",
                        classId));
    }

    @Transactional
    public long student(long classId, Map<String, Object> body) {
        access.classAccess(classId);
        studentNumbers.lockLoginIdentifiers();
        Map<String, Object> schoolClass =
                database.one("SELECT term_id FROM classes WHERE id=? FOR UPDATE", classId);
        String number = studentNumbers.resolve(optionalText(body, "studentNo", 64));
        List<Map<String, Object>> existing =
                database.list("SELECT id,name FROM students WHERE student_no=? FOR UPDATE", number);
        long studentId;
        if (existing.isEmpty())
            studentId =
                    database.insert(
                            "students",
                            fields("student_no", number, "name", text(body, "name", 80)));
        else {
            studentId = id(existing.get(0).get("id"));
            if (!existing.get(0).get("name").equals(text(body, "name", 80)))
                throw new BusinessException("答题编号 / 学号对应的姓名不同，请检查名单");
            if (database.count(
                            "SELECT COUNT(*) FROM class_enrollments WHERE student_id=? AND"
                                    + " term_id=? AND left_at IS NULL",
                            studentId,
                            schoolClass.get("term_id"))
                    > 0) throw new BusinessException("该学生在本学期已有有效班级，请由管理员处理转班");
            if (!access.user().role().equals("admin") && database.count(
                            "SELECT COUNT(*) FROM class_enrollments WHERE student_id=? AND term_id=? AND class_id<>?",
                            studentId, schoolClass.get("term_id"), classId) > 0)
                throw new BusinessException(HttpStatus.FORBIDDEN, "该学生本学期曾在其他班级，请联系管理员办理转班");
        }
        database.insert(
                "class_enrollments",
                fields(
                        "class_id",
                        classId,
                        "term_id",
                        schoolClass.get("term_id"),
                        "student_id",
                        studentId,
                        "class_number",
                        optionalText(body, "classNumber", 20),
                        "joined_at",
                        LocalDateTime.now(ZoneOffset.UTC)));
        return studentId;
    }

    @Transactional
    public void updateStudent(long classId, long studentId, Map<String, Object> body) {
        access.classAccess(classId);
        database.one("SELECT id FROM classes WHERE id=? FOR UPDATE", classId);
        database.one(
                "SELECT id FROM class_enrollments WHERE class_id=? AND student_id=? AND left_at IS"
                        + " NULL",
                classId,
                studentId);
        database.execute(
                "UPDATE students SET name=? WHERE id=?", text(body, "name", 80), studentId);
        database.execute(
                "UPDATE class_enrollments SET class_number=? WHERE class_id=? AND student_id=? AND"
                        + " left_at IS NULL",
                optionalText(body, "classNumber", 20),
                classId,
                studentId);
        access.audit("update", "student", studentId);
    }

    @Transactional
    public void leaveClass(long classId, long studentId) {
        access.classAccess(classId);
        database.one("SELECT id FROM classes WHERE id=? FOR UPDATE", classId);
        database.execute(
                "UPDATE class_enrollments SET left_at=UTC_TIMESTAMP(3) WHERE class_id=? AND"
                        + " student_id=? AND left_at IS NULL",
                classId,
                studentId);
        access.audit("leave_class", "student", studentId);
    }

    @Transactional
    public void transferStudent(long sourceClassId, long studentId, Map<String, Object> body) {
        access.administrator();
        long targetClassId = id(body.get("targetClassId"));
        if (sourceClassId == targetClassId) throw new BusinessException("请选择另一个班级");
        long firstClassId = Math.min(sourceClassId, targetClassId);
        long secondClassId = Math.max(sourceClassId, targetClassId);
        var first = database.one("SELECT term_id FROM classes WHERE id=? AND status='active' FOR UPDATE", firstClassId);
        var second = database.one("SELECT term_id FROM classes WHERE id=? AND status='active' FOR UPDATE", secondClassId);
        if (!first.get("term_id").equals(second.get("term_id")))
            throw new BusinessException("仅支持同一学期内转班");
        var enrollment = database.one(
                "SELECT id FROM class_enrollments WHERE class_id=? AND student_id=? AND left_at IS NULL FOR UPDATE",
                sourceClassId, studentId);
        database.execute("UPDATE class_enrollments SET left_at=UTC_TIMESTAMP(3) WHERE id=?", enrollment.get("id"));
        database.insert("class_enrollments", fields(
                "class_id", targetClassId, "term_id", first.get("term_id"), "student_id", studentId,
                "class_number", optionalText(body, "classNumber", 20), "joined_at", LocalDateTime.now(ZoneOffset.UTC)));
        access.audit("transfer_class", "student", studentId);
    }
}
