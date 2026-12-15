package cn.labmanager.schedule;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.lesson.LessonService;
import cn.labmanager.lesson.VenueService;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

@Service
public class ScheduleService {
    private final Database database;
    private final AccessControl access;
    private final LessonService lessons;
    private final VenueService venues;
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("Asia/Shanghai");

    public ScheduleService(
            Database database, AccessControl access, LessonService lessons, VenueService venues) {
        this.database = database;
        this.access = access;
        this.lessons = lessons;
        this.venues = venues;
    }

    public static String digest(String value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Map<String, Object> byNameOrCode(String table, String value, long termId) {
        if (!Set.of("classes", "courses", "rooms").contains(table))
            throw new IllegalArgumentException();
        List<Map<String, Object>> matches =
                database.list(
                        "SELECT id FROM "
                                + table
                                + " WHERE code=? AND status='active'"
                                + (table.equals("classes") ? " AND term_id=?" : ""),
                        table.equals("classes")
                                ? new Object[] {value, termId}
                                : new Object[] {value});
        if (matches.isEmpty()) {
            matches =
                    database.list(
                            "SELECT id FROM "
                                    + table
                                    + " WHERE name=? AND status='active'"
                                    + (table.equals("classes") ? " AND term_id=?" : ""),
                            table.equals("classes")
                                    ? new Object[] {value, termId}
                                    : new Object[] {value});
        }
        String label =
                switch (table) {
                    case "classes" -> "班级";
                    case "courses" -> "课程";
                    default -> "上课地点";
                };
        if (matches.isEmpty())
            throw new BusinessException("找不到「" + value + "」对应的" + label + "，请先创建或在预览中重新选择。");
        if (matches.size() > 1)
            throw new BusinessException(label + "「" + value + "」有多个同名记录，请使用编码区分。");
        return matches.get(0);
    }

    public void conflict(
            long lessonId,
            long classId,
            long teacherId,
            long roomId,
            LocalDateTime start,
            LocalDateTime end) {
        conflictExcept(lessonId,classId,teacherId,roomId,start,end,0);
    }

    private void conflictExcept(long lessonId,long classId,long teacherId,long roomId,
                                LocalDateTime start, LocalDateTime end,long exchangeId) {
        var collision = database.list(
                        "SELECT class_id,teacher_id FROM lesson_sessions WHERE id<>? AND id<>? AND status<>'cancelled'"
                                + " AND scheduled_at<? AND scheduled_ends_at>? AND (class_id=? OR"
                                + " teacher_id=? OR COALESCE(actual_room_id,scheduled_room_id)=?)"
                                + " ORDER BY (teacher_id=?) DESC,(class_id=?) DESC,id LIMIT 1",
                        lessonId, exchangeId,
                        end,
                        start,
                        classId,
                        teacherId,
                        roomId,
                        teacherId,
                        classId);
        if (!collision.isEmpty()) {
            var existing = collision.get(0);
            String occupied = id(existing.get("teacher_id")) == teacherId
                    ? "本教师已有课次" : id(existing.get("class_id")) == classId
                    ? "该班级已有课次" : "该机房或教室已被占用";
            throw new BusinessException(HttpStatus.CONFLICT,
                    start.atZone(ZoneOffset.UTC).withZoneSameInstant(SCHOOL_ZONE).toLocalDate()
                    + "：" + occupied + "，请选择其他节次或地点");
        }
    }

    private LocalDateTime utc(LocalDate date, Object time) {
        return LocalDateTime.of(date, LocalTime.parse(time.toString()))
                .atZone(SCHOOL_ZONE)
                .withZoneSameInstant(ZoneOffset.UTC)
                .toLocalDateTime();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> importTimetable(Map<String, Object> body) {
        return saveTimetable(body, true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> addEntry(Map<String, Object> body) {
        Map<String, Object> payload = new LinkedHashMap<>(body);
        payload.put("rows", List.of(body));
        return saveTimetable(payload, false);
    }

    private void lockSchedule() {
        // All writers share the slot lock because the same room can serve different grades or terms.
        database.execute("INSERT INTO system_settings(setting_key,value) VALUES('schedule.write.lock',JSON_OBJECT())"
                + " ON DUPLICATE KEY UPDATE setting_key=VALUES(setting_key)");
    }

    public Map<String, String> daysOff(long termId) {
        var rows = database.list("SELECT value FROM system_settings WHERE setting_key=?", dayOffKey(termId));
        Map<String, String> dates = new TreeMap<>();
        if (!rows.isEmpty() && database.parse(rows.get(0).get("value").toString()) instanceof Map<?, ?> stored)
            stored.forEach((date, reason) -> dates.put(date.toString(), reason.toString()));
        return dates;
    }

    private static final String LEGACY_COURSES =
            " FROM lesson_sessions l JOIN users old_teacher ON old_teacher.id=l.teacher_id"
            + " WHERE l.class_id=? AND old_teacher.role='admin' AND l.origin_entry_id IS NOT NULL"
            + " AND l.status='scheduled' AND l.scheduled_at>UTC_TIMESTAMP(3)";

    public Map<String, Object> handoverOptions(long classId) {
        access.administrator();
        access.classAccess(classId);
        var teachers = database.list(
                "SELECT u.id,u.display_name FROM users u JOIN teacher_classes t ON t.user_id=u.id"
                        + " WHERE t.class_id=? AND u.status='active' AND u.role='teacher' ORDER BY u.display_name,u.id",
                classId);
        return fields("count", database.count("SELECT COUNT(*)" + LEGACY_COURSES, classId),
                "teachers", teachers);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> handover(long classId, Map<String, Object> body) {
        access.administrator();
        lockSchedule();
        access.classAccess(classId);
        long teacherId = id(body.get("teacherId"));
        var grant = database.list(
                "SELECT u.id FROM users u JOIN teacher_classes t ON t.user_id=u.id"
                        + " WHERE t.class_id=? AND u.id=? AND u.status='active' AND u.role='teacher' FOR UPDATE",
                classId, teacherId);
        if (grant.isEmpty()) throw new BusinessException("请先将班级分配给这位已启用的教师");
        var lessons = database.list("SELECT l.id,l.lesson_date,l.scheduled_at,l.scheduled_ends_at"
                + LEGACY_COURSES + " ORDER BY l.scheduled_at,l.id FOR UPDATE", classId);
        if (lessons.isEmpty()) throw new BusinessException("此班没有可移交的旧课表课次");
        if (lessons.size() != integer(body, "expectedCount", 1, Integer.MAX_VALUE))
            throw new BusinessException(HttpStatus.CONFLICT, "可移交数量已改变，请关闭后重新打开核对");
        Instant previousEnd = Instant.MIN;
        for (var lesson : lessons) {
            Instant startsAt = Instant.parse(lesson.get("scheduled_at").toString());
            Instant endsAt = Instant.parse(lesson.get("scheduled_ends_at").toString());
            boolean occupied = startsAt.isBefore(previousEnd) || !database.list(
                    "SELECT id FROM lesson_sessions WHERE teacher_id=? AND status<>'cancelled'"
                            + " AND scheduled_at<? AND scheduled_ends_at>? LIMIT 1",
                    teacherId,
                    LocalDateTime.ofInstant(endsAt, ZoneOffset.UTC),
                    LocalDateTime.ofInstant(startsAt, ZoneOffset.UTC)).isEmpty();
            if (occupied) throw new BusinessException(HttpStatus.CONFLICT,
                    lesson.get("lesson_date") + "：该教师已有课次，未移交任何课次");
            previousEnd = endsAt;
        }
        int transferred = 0;
        for (var lesson : lessons) {
            transferred += database.execute(
                    "UPDATE lesson_sessions SET teacher_id=?,version=version+1 WHERE id=? AND status='scheduled'",
                    teacherId, lesson.get("id"));
        }
        access.audit("handover_timetable", "class", classId);
        return fields("transferred", transferred);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> changeDayOff(long termId, LocalDate date, Map<String, Object> body) {
        access.administrator();
        lockSchedule();
        var term = database.one("SELECT starts_on,ends_on FROM terms WHERE id=? AND status='active' FOR UPDATE", termId);
        if (date.isBefore(LocalDate.now(SCHOOL_ZONE)) ||
                date.isBefore(LocalDate.parse(term.get("starts_on").toString())) ||
                date.isAfter(LocalDate.parse(term.get("ends_on").toString())))
            throw new BusinessException("请选择学期内尚未过去的日期");
        if (!(body.get("dayOff") instanceof Boolean cancel))
            throw new BusinessException("请选择设置停课或恢复排课");
        var dates = daysOff(termId);
        int cancelled = 0;
        if (cancel) {
            dates.put(date.toString(), text(body, "reason", 100));
            var affected = database.list(
                    "SELECT DISTINCT l.class_id,l.course_id FROM lesson_sessions l JOIN classes c ON c.id=l.class_id"
                            + " WHERE c.term_id=? AND l.lesson_date=? AND l.status='scheduled' AND l.scheduled_at>UTC_TIMESTAMP(3)",
                    termId, date);
            cancelled = database.execute(
                    "UPDATE lesson_sessions l JOIN classes c ON c.id=l.class_id SET l.status='cancelled',l.version=l.version+1"
                            + " WHERE c.term_id=? AND l.lesson_date=? AND l.status='scheduled' AND l.scheduled_at>UTC_TIMESTAMP(3)",
                    termId, date);
            for (var pair : affected) venues.reconcile(id(pair.get("class_id")), id(pair.get("course_id")));
        } else {
            dates.remove(date.toString());
        }
        database.execute("INSERT INTO system_settings(setting_key,value,updated_by) VALUES(?,?,?)"
                        + " ON DUPLICATE KEY UPDATE value=VALUES(value),updated_by=VALUES(updated_by),version=version+1",
                dayOffKey(termId), database.json(dates), access.user().id());
        access.audit(cancel ? "schedule_day_off" : "remove_schedule_day_off", "term", termId);
        return fields("cancelled", cancelled, "dates", dates);
    }

    private String dayOffKey(long termId) {
        return "schedule.days-off." + termId;
    }

    private String mode(long term) {
        var rows = database.list("SELECT value FROM system_settings WHERE setting_key=?", "schedule.mode." + term);
        return rows.isEmpty() ? "mixed" : database.parse(rows.get(0).get("value").toString()).toString();
    }

    private String draftKey(long term) {
        return "schedule.draft." + term + "." + access.user().id();
    }

    private Map<String,Object> draft(long term) {
        var found = database.list("SELECT version,value FROM system_settings WHERE setting_key=?",draftKey(term));
        if (found.isEmpty()) return fields("version",0,"rows",List.of());
        var row = found.get(0);
        return fields("version",row.get("version"),"rows",database.parse(row.get("value").toString()));
    }

    public Map<String,Object> planning(long term) {
        var actor=access.user();
        if (actor.role().equals("teacher")) return fields("mode",mode(term));
        access.administrator();
        var grants = database.list("""
            SELECT DISTINCT u.id,u.username,u.display_name,t.class_id
            FROM teacher_classes t JOIN users u ON u.id=t.user_id
            JOIN classes c ON c.id=t.class_id
            WHERE c.term_id=? AND c.status='active' AND u.role='teacher' AND u.status='active'
            ORDER BY u.display_name,u.id,t.class_id
            """,term);
        return fields("mode",mode(term),"teachers",grants,"draft",draft(term));
    }

    private void setting(String key,Object value) {
        database.execute("""
            INSERT INTO system_settings(setting_key,value,updated_by,version) VALUES (?,?,?,1)
            ON DUPLICATE KEY UPDATE value=VALUES(value),updated_by=VALUES(updated_by),version=version+1
            """,key,database.json(value),access.user().id());
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> plan(long term,Map<String,Object> body) {
        access.administrator();
        lockSchedule();
        database.one("SELECT id FROM terms WHERE id=? AND status='active' FOR UPDATE",term);
        String action=choice(body,"action","mode","save","preview","publish");
        if (action.equals("mode")) {
            String policy=choice(body,"mode","mixed","central","teacher");
            setting("schedule.mode."+term,policy);
            access.audit("schedule_mode","term",term);
            return fields("mode",policy);
        }
        if ("teacher".equals(mode(term))) throw new BusinessException("自主排课模式下请由教师排课");
        var current=draft(term);
        int version=integer(body,"version",0,Integer.MAX_VALUE);
        if (version!=((Number)current.get("version")).intValue())
            throw new BusinessException(HttpStatus.CONFLICT,"草稿已变更，请刷新课表后重试");
        if (action.equals("save")) {
            if (!(body.get("rows") instanceof List<?> rows) || rows.size()>500 ||
                    rows.stream().anyMatch(r -> !(r instanceof Map<?,?>)) || database.json(rows).length()>500000)
                throw new BusinessException("草稿最多 500 行，请检查文件");
            setting(draftKey(term),rows);
            return draft(term);
        }
        boolean preview=action.equals("preview");
        var result=saveTimetable(fields("termId",term,"rows",current.get("rows"),
            "idempotencyKey","admin-plan-"+term+"-"+access.user().id()+"-"+version),false,true);
        if (preview) {
            // Run the very same conflict checks, including collisions between draft rows.
            org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        } else {
            if (!digest(database.json(result)).equals(text(body,"confirmation",64)))
                throw new BusinessException("排课结果已发生变化，请重新检查");
            setting(draftKey(term),List.of());
        }
        return fields("summary",result,"confirmation",digest(database.json(result)));
    }

    private long assignedTeacher(long classId,String username) {
        var grant = database.list("""
            SELECT u.id FROM users u JOIN teacher_classes t ON t.user_id=u.id
            WHERE t.class_id=? AND u.username=? AND u.status='active' AND u.role='teacher' FOR UPDATE
            """,classId,username);
        if (grant.size()!=1) throw new BusinessException("请选择已启用且已分配该班级的任课教师");
        return id(grant.get(0).get("id"));
    }

    private Map<String, Object> saveTimetable(Map<String, Object> body, boolean replace) {
        return saveTimetable(body,replace,false);
    }

    private Map<String, Object> saveTimetable(Map<String, Object> body, boolean replace, boolean adminPlan) {
        CurrentUser actor = access.user();
        if (adminPlan) access.administrator();
        else if (!actor.role().equals("teacher"))
            throw new BusinessException(HttpStatus.FORBIDDEN, "日常课表由授课教师添加或导入");
        long termId = id(body.get("termId"));
        String key = text(body, "idempotencyKey", 160);
        lockSchedule();
        if (!adminPlan && "central".equals(mode(termId))) throw new BusinessException("本学期由管理员统一排课");
        String teacherScope = access.classFilter("l.class_id");
        Map<String, Object> term =
                database.one(
                        "SELECT * FROM terms WHERE id=? AND status='active' FOR UPDATE", termId);
        List<Map<String, Object>> duplicate =
                database.list(
                        "SELECT id,summary,created_by FROM import_batches WHERE kind='timetable' AND"
                                + " idempotency_key=?",
                        key);
        if (!duplicate.isEmpty()) {
            if (id(duplicate.get(0).get("created_by")) != actor.id())
                throw new BusinessException(HttpStatus.CONFLICT, "请重新打开课表表单后再保存");
            return fields(
                    "reused",
                    true,
                    "summary",
                    database.parse(duplicate.get(0).get("summary").toString()));
        }
        if (!(body.get("rows") instanceof List<?> rows) || rows.isEmpty() || rows.size() > 500)
            throw new BusinessException("课表导入需要 1～500 行");
        if (replace && rows.stream().anyMatch(row -> row instanceof Map<?, ?> values
                && !Objects.toString(values.get("_originalRow"), "").isBlank()))
            throw new BusinessException("失败行修正表不能替换完整课表，请先在原预览中回填修正表");
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        LocalDate effective = replace ? LocalDate.parse(text(body, "effectiveFrom", 10)) :
                    LocalDate.parse(term.get("starts_on").toString()).isAfter(today)
                        ? LocalDate.parse(term.get("starts_on").toString()) : today,
                firstMonday = LocalDate.parse(term.get("first_week_monday").toString()),
                termStart = LocalDate.parse(term.get("starts_on").toString()),
                termEnd = LocalDate.parse(term.get("ends_on").toString());
        if (effective.isBefore(termStart) || effective.isAfter(termEnd))
            throw new BusinessException("生效日期必须在学期内");
        if (effective.isBefore(today))
            throw new BusinessException("整学期课表替换不能覆盖过去日期，请选择今天或之后的生效日期");
        long batchId =
                database.insert(
                        "import_batches",
                        fields(
                                "kind",
                                "timetable",
                                "idempotency_key",
                                key,
                                "status",
                                "processing",
                                "created_by",
                                actor.id()));
        long version =
                database.count(
                        "SELECT COALESCE(MAX(version),0)+1 FROM timetable_versions WHERE term_id=?",
                        termId);
        long versionId =
                database.insert(
                        "timetable_versions",
                        fields(
                                "term_id",
                                termId,
                                "version",
                                version,
                                "effective_from",
                                effective,
                                "import_batch_id",
                                batchId,
                                "created_by",
                                actor.id(),
                                "status",
                                "published",
                                "published_at",
                                LocalDateTime.now(ZoneOffset.UTC)));
        LocalDateTime effectiveUtc =
                effective
                        .atStartOfDay(SCHOOL_ZONE)
                        .withZoneSameInstant(ZoneOffset.UTC)
                        .toLocalDateTime();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var daysOff = daysOff(termId);
        int replaced = replace ? database.execute(
                "UPDATE lesson_sessions l JOIN classes c ON c.id=l.class_id SET"
                        + " l.status='cancelled',l.version=l.version+1 WHERE c.term_id=? AND"
                        + " l.teacher_id=? AND " + teacherScope + " AND"
                        + " l.created_by=l.teacher_id AND l.origin_entry_id IS NOT NULL AND l.status='scheduled' AND"
                        + " l.scheduled_at>=? AND l.scheduled_at>? AND NOT EXISTS(SELECT 1 FROM timetable_adjustments"
                        + " adjustment WHERE adjustment.lesson_id=l.id AND"
                        + " adjustment.status='applied')",
                termId,
                actor.id(),
                effectiveUtc,
                now) : 0;
        int created = 0, kept = 0, skippedDaysOff = 0, skippedPastRows = 0;
        Set<String> seenEntries = new HashSet<>();
        Map<String, long[]> affected = new LinkedHashMap<>();
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> row = (Map<String, Object>) rows.get(rowIndex);
            try {
                long
                        classId =
                                id(
                                        byNameOrCode("classes", text(row, "classCode", 80), termId)
                                                .get("id")),
                        courseId =
                                id(
                                        byNameOrCode("courses", text(row, "courseCode", 80), termId)
                                                .get("id")),
                        roomId =
                                id(
                                        byNameOrCode("rooms", text(row, "roomCode", 80), termId)
                                                .get("id"));
                access.classAccess(classId);
                int weekday = integer(row, "weekday", 1, 7),
                        periodNo = integer(row, "periodNo", 1, 16),
                        startWeek = integer(row, "startWeek", 1, 54),
                        endWeek = integer(row, "endWeek", startWeek, 54);
                String pattern = Objects.toString(row.get("weekPattern"), "all");
                if (pattern.isBlank()) pattern = "all";
                pattern =
                        switch (pattern) {
                            case "单周" -> "odd";
                            case "双周" -> "even";
                            case "全部", "每周" -> "all";
                            default -> pattern;
                        };
                if (!Set.of("all", "odd", "even").contains(pattern))
                    throw new BusinessException("单双周请填写每周、单周或双周");
                Map<String, Object> period =
                        database.one(
                                "SELECT id,starts_at,ends_at FROM time_periods WHERE term_id=? AND"
                                        + " period_no=?",
                                termId,
                                periodNo);
                long teacherId = actor.id();
                String teacherUsername = optionalText(row, "teacherUsername", 80);
                if (adminPlan) teacherId = assignedTeacher(classId,text(row,"teacherUsername",80));
                else if (teacherUsername != null && !teacherUsername.equals(actor.username()))
                    throw new BusinessException(HttpStatus.FORBIDDEN, "只能为当前登录教师排课，请清除旧模板中的其他教师账号");
                String stableKey = classId + "-" + courseId + "-" + weekday + "-" + periodNo;
                if (!seenEntries.add(stableKey)) throw new BusinessException("同一个班级、课程和节次不能在一批内重复");
                affected.putIfAbsent(classId + ":" + courseId, new long[] {classId, courseId});
                int candidates = 0;
                long entryId =
                        database.insert(
                                "timetable_entries",
                                fields(
                                        "version_id",
                                        versionId,
                                        "term_id",
                                        termId,
                                        "stable_key",
                                        stableKey,
                                        "class_id",
                                        classId,
                                        "course_id",
                                        courseId,
                                        "teacher_id",
                                        teacherId,
                                        "weekday",
                                        weekday,
                                        "period_id",
                                        period.get("id"),
                                        "room_id",
                                        roomId));
                Set<Integer> chosen = null;
                if (!replace && row.containsKey("selectedWeeks")) {
                    if (!(row.get("selectedWeeks") instanceof List<?> weeks) || weeks.isEmpty() || weeks.size() > 54)
                        throw new BusinessException("请指定教学周");
                    chosen = new HashSet<>();
                    for (Object n : weeks) {
                        if (!(n instanceof Integer w) || w < startWeek || w > endWeek)
                            throw new BusinessException("指定周次超出范围");
                        chosen.add(w);
                    }
                }
                for (int week = startWeek; week <= endWeek; week++) {
                    if (chosen != null && !chosen.contains(week)) continue;
                    if ((pattern.equals("odd") && week % 2 == 0)
                            || (pattern.equals("even") && week % 2 == 1)) continue;
                    LocalDate date = firstMonday.plusWeeks(week - 1).plusDays(weekday - 1);
                    if (date.isBefore(effective)
                            || date.isBefore(termStart)
                            || date.isAfter(termEnd)) continue;
                    LocalDateTime start = utc(date, period.get("starts_at")),
                            end = utc(date, period.get("ends_at"));
                    if (!start.isAfter(now)) continue;
                    candidates++;
                    if (daysOff.containsKey(date.toString())) {
                        if (!replace && !adminPlan) throw new BusinessException(date + " 是学校停课日，请选择其他日期");
                        skippedDaysOff++;
                        continue;
                    }
                    database.insert(
                            "timetable_entry_weeks", fields("entry_id", entryId, "week_no", week));
                    if (hasAdjustment(teacherId, termId, stableKey, date)) {
                        kept++;
                        continue;
                    }
                    if (database.count(
                                    "SELECT COUNT(*) FROM lesson_sessions WHERE class_id=? AND"
                                            + " course_id=? AND teacher_id=? AND lesson_date=? AND period_id=?"
                                            + " AND scheduled_room_id=? AND"
                                            + " status<>'cancelled'",
                                    classId,
                                    courseId,
                                    teacherId,
                                    date,
                                    period.get("id"),
                                    roomId)
                            > 0) {
                        kept++;
                        continue;
                    }
                    conflict(0, classId, teacherId, roomId, start, end);
                    Map<String, Object> room =
                            database.one("SELECT kind FROM rooms WHERE id=?", roomId);
                    database.insert(
                            "lesson_sessions",
                            fields(
                                    "class_id",
                                    classId,
                                    "course_id",
                                    courseId,
                                    "teacher_id",
                                    teacherId,
                                    "origin_entry_id",
                                    entryId,
                                    "period_id",
                                    period.get("id"),
                                    "occurrence_key",
                                    digest(entryId + "-" + date),
                                    "lesson_date",
                                    date,
                                    "scheduled_at",
                                    start,
                                    "scheduled_ends_at",
                                    end,
                                    "scheduled_room_id",
                                    roomId,
                                    "actual_room_id",
                                    roomId,
                                    "venue",
                                    room.get("kind"),
                                    "created_by",
                                    actor.id()));
                    created++;
                }
                if (candidates == 0) {
                    if (!replace) throw new BusinessException("所选周次没有未开始的上课日期");
                    skippedPastRows++;
                }
            } catch (BusinessException exception) {
                throw new BusinessException(
                        exception.getStatus(),
                        "课表第 " + (rowIndex + 2) + " 行：" + exception.getMessage() + "；本次导入未保存");
            }
        }
        if (adminPlan && created == 0) throw new BusinessException("没有可新增的课次，请检查重复、日期和停课安排");
        if (replace && created + kept == 0)
            throw new BusinessException("文件中没有可安排的未开始课次，本次未替换原课表");
        if (replace) database.execute(
                "UPDATE timetable_versions SET status='superseded' WHERE term_id=? AND id<>? AND"
                        + " created_by=? AND status='published'",
                termId,
                versionId,
                actor.id());
        Map<String, Object> summary =
                fields("created", created, "preserved", kept, "replaced", replaced,
                        "skippedDaysOff", skippedDaysOff, "skippedPastRows", skippedPastRows, "version", version);
        database.execute(
                "UPDATE import_batches SET status='completed',summary=? WHERE id=?",
                database.json(summary),
                batchId);
        if (replace) {
            for (var pair : database.list("SELECT DISTINCT l.class_id,l.course_id FROM lesson_sessions l"
                    + " JOIN classes c ON c.id=l.class_id WHERE c.term_id=? AND l.teacher_id=? AND "
                    + teacherScope, termId, actor.id()))
                affected.putIfAbsent(pair.get("class_id") + ":" + pair.get("course_id"),
                        new long[] {id(pair.get("class_id")), id(pair.get("course_id"))});
        }
        for (var pair : affected.values()) {
            if (adminPlan) venues.reconcile(pair[0],pair[1]);
            else reconcileTeacherSchedule(actor.id(), pair[0], pair[1]);
        }
        access.audit(replace ? "import" : "append", "timetable", versionId);
        return summary;
    }

    private boolean hasAdjustment(long teacherId, long termId, String stableKey, LocalDate date) {
        // Use the original occurrence; a moved lesson no longer has its original calendar date.
        return database.count(
                "SELECT COUNT(*) FROM timetable_entries e JOIN lesson_sessions l ON l.origin_entry_id=e.id"
                        + " JOIN timetable_adjustments a ON a.lesson_id=l.id AND a.status='applied'"
                        + " WHERE e.term_id=? AND e.stable_key=? AND l.teacher_id=?"
                        + " AND l.occurrence_key=SHA2(CONCAT(e.id,'-',?),256)",
                termId, stableKey, teacherId, date) > 0;
    }

    private void reconcileTeacherSchedule(long actorId, long classId, long courseId) {
        // A teacher's edit must not reassign the location of another teacher's scheduled lesson.
        if (database.count("SELECT COUNT(*) FROM lesson_sessions WHERE class_id=? AND course_id=?"
                + " AND teacher_id<>? AND status='scheduled'", classId, courseId, actorId) == 0)
            venues.reconcile(classId, courseId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void adjust(long lessonId, Map<String, Object> body) {
        lockSchedule();
        adjustOne(lessonId, body, false);
    }

    public List<Map<String,Object>> history(long lessonId) {
        var actor = access.user();
        var lesson = lessons.accessible(lessonId, false);
        if (!actor.role().equals("admin") && actor.id() != id(lesson.get("teacher_id")))
            throw new BusinessException(HttpStatus.FORBIDDEN, "只能查看自己的调课记录");
        return database.list("""
                SELECT type, reason, created_at,
                    JSON_UNQUOTE(JSON_EXTRACT(before_snapshot,'$.lesson_date')) old_date,
                    JSON_UNQUOTE(JSON_EXTRACT(before_snapshot,'$.period_id')) old_period,
                    COALESCE(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(before_snapshot,'$.actual_room_id')),'null'),
                    JSON_UNQUOTE(JSON_EXTRACT(before_snapshot,'$.scheduled_room_id'))) old_room,
                    JSON_UNQUOTE(JSON_EXTRACT(after_snapshot,'$.lesson_date')) new_date
                FROM timetable_adjustments WHERE lesson_id=? AND status='applied'
                ORDER BY id DESC LIMIT 30
                """, lessonId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void adjustSet(List<Map<String,Object>> changes, boolean preview) {
        if (changes == null || changes.isEmpty() || changes.size() > 54)
            throw new BusinessException("一次调整限 1～54 节");
        if (!preview) lockSchedule();
        var seen = new HashSet<Long>();
        var dates = new HashSet<String>();
        for (var change : changes) {
            long lessonId = id(change.get("lessonId"));
            if (!seen.add(lessonId)) throw new BusinessException("重复课次");
            if ("move".equals(change.get("type")) && !dates.add(text(change,"date",10)))
                throw new BusinessException("批量调课的目标日期重复，请分开调整");
            adjustOne(lessonId, change, preview);
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void swap(long term, Map<String,Object> body) {
        access.administrator();
        lockSchedule();
        long first = id(body.get("first")), second = id(body.get("second"));
        if (first==second) throw new BusinessException("请选择两节不同的课");
        var x = lessons.accessible(first,true);
        var y = lessons.accessible(second,true);
        for (var lesson: List.of(x,y)) {
            if (!"scheduled".equals(lesson.get("status")) || lesson.get("period_id")==null ||
                    database.count("SELECT COUNT(*) FROM classes c JOIN terms t ON t.id=c.term_id WHERE c.id=? AND t.id=? AND t.status='active'", lesson.get("class_id"),term)!=1)
                throw new BusinessException("只能交换同一启用学期的未开始常规课次");
        }
        if (x.get("scheduled_at").equals(y.get("scheduled_at")))
            throw new BusinessException("请选择不同时间的课次");
        String reason="交换课次："+text(body,"reason",230);
        adjustOne(first,swapTarget(body,"firstVersion",y,reason),false,second);
        adjustOne(second,swapTarget(body,"secondVersion",x,reason),false,0);
    }

    private Map<String,Object> swapTarget(Map<String,Object> body,String key,Map<String,Object> to,String reason) {
        return fields("version",body.get(key),"reason",reason,"type","move",
            "idempotencyKey",UUID.randomUUID().toString(),"date",to.get("lesson_date").toString(),
            "periodId",to.get("period_id"),"roomId",to.get("actual_room_id")!=null ?
            to.get("actual_room_id"):to.get("scheduled_room_id"));
    }

    // Published weeks are materialized. Keep the original import and record the effective rule
    // on each affected week; a separate manual adjustment always takes precedence.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Object changeRule(long entryId, Map<String,Object> body, boolean preview) {
        var actor = access.user();
        boolean admin = "admin".equals(actor.role());
        if (!admin && !"teacher".equals(actor.role()))
            throw new BusinessException(HttpStatus.FORBIDDEN,"无排课权限");
        lockSchedule();
        int from = integer(body,"fromWeek",1,54), weekday = integer(body,"weekday",1,7);
        String pattern = choice(body,"pattern","all","odd","even");
        long period = id(body.get("periodId")), room = id(body.get("roomId"));
        String reason = "调整后续课程：" + text(body,"reason",230);
        var term = database.one("""
            SELECT t.id,t.first_week_monday FROM terms t JOIN classes c ON c.term_id=t.id
            JOIN lesson_sessions l ON l.class_id=c.id WHERE l.origin_entry_id=?
            AND c.status='active' AND t.status='active' LIMIT 1 FOR UPDATE
            """,entryId);
        if (!admin && "central".equals(mode(id(term.get("id")))))
            throw new BusinessException("本学期由管理员统一调课");
        var monday = LocalDate.parse(term.get("first_week_monday").toString());
        var rows = database.list("""
            SELECT l.id,l.version,l.class_id,l.teacher_id,l.lesson_date,l.period_id,
                   COALESCE(l.actual_room_id,l.scheduled_room_id) room_id
            FROM lesson_sessions l WHERE l.origin_entry_id=? AND l.status='scheduled'
            AND l.scheduled_at>UTC_TIMESTAMP(3) AND NOT EXISTS (
              SELECT 1 FROM timetable_adjustments a WHERE a.lesson_id=l.id AND a.status='applied'
              AND JSON_EXTRACT(a.after_snapshot,'$.scheduleRule') IS NULL)
            ORDER BY l.lesson_date,l.id FOR UPDATE
            """,entryId);
        var targets = new ArrayList<Map<String,Object>>();
        var dates = new HashSet<LocalDate>();
        for (var row : rows) {
            long owner = id(row.get("teacher_id"));
            if (!admin && owner != actor.id()) continue;
            LocalDate date = LocalDate.parse(row.get("lesson_date").toString());
            int week = (int) java.time.temporal.ChronoUnit.WEEKS.between(monday,date)+1;
            if (week < from || ("odd".equals(pattern) && week%2==0)
                    || ("even".equals(pattern) && week%2!=0)) continue;
            long teacher = body.get("teacherId")==null ? owner : id(body.get("teacherId"));
            if (teacher != owner) {
                if (!admin) throw new BusinessException(HttpStatus.FORBIDDEN,"只有管理员能更换教师");
                database.one("""
                    SELECT u.id FROM users u JOIN teacher_classes t ON t.user_id=u.id
                    WHERE t.class_id=? AND u.id=? AND u.status='active' AND u.role='teacher' FOR UPDATE
                    """, row.get("class_id"),teacher);
            }
            var target = monday.plusWeeks(week-1).plusDays(weekday-1);
            if (!dates.add(target)) throw new BusinessException("同一周存在多个课次，请单独调整");
            if (date.equals(target) && String.valueOf(period).equals(String.valueOf(row.get("period_id")))
                    && String.valueOf(room).equals(String.valueOf(row.get("room_id"))) && teacher==owner) continue;
            targets.add(fields("lessonId",row.get("id"),"version",row.get("version"),"week",week,
                    "oldDate",date.toString(),"date",target.toString(),"periodId",period,"roomId",room,
                    "teacherId",teacher,"type","move","reason",reason,"fromWeek",from,"pattern",pattern));
        }
        if (targets.isEmpty()) throw new BusinessException("没有需要变更的未来课次，请检查生效周、单双周和目标安排");
        String token = digest(entryId+":"+database.json(targets));
        if (!preview && !token.equals(text(body,"confirmation",64)))
            throw new BusinessException("课表已变化，请重新预览");
        for (var change : targets) {
            var request = new LinkedHashMap<>(change);
            request.put("idempotencyKey",UUID.randomUUID().toString());
            try {
                adjustOne(id(change.get("lessonId")),request,preview,0,change);
            } catch (BusinessException e) {
                throw new BusinessException(e.getStatus(),"第"+change.get("week")+"周（"+change.get("date")+"）："+e.getMessage());
            }
        }
        return fields("confirmation",token,"targets",targets);
    }

    private void adjustOne(long lessonId, Map<String,Object> body, boolean preview) {
        adjustOne(lessonId,body,preview,0);
    }
    private void adjustOne(long lessonId, Map<String,Object> body, boolean preview,long exchangeId) {
        adjustOne(lessonId,body,preview,exchangeId,null);
    }
    private void adjustOne(long lessonId, Map<String,Object> body, boolean preview,long exchangeId,
                           Map<String,Object> rule) {
        CurrentUser actor = access.user();
        Map<String, Object> observed = lessons.accessible(lessonId, false);
        if (!actor.role().equals("admin") && id(observed.get("teacher_id")) != actor.id())
            throw new BusinessException(HttpStatus.FORBIDDEN, "只能调整自己的课次");
        long classId = id(observed.get("class_id"));
        Map<String, Object> schoolClass =
                database.one("SELECT term_id FROM classes WHERE id=?", classId);
        Map<String, Object> term =
                database.one(
                        "SELECT id,starts_on,ends_on FROM terms WHERE id=? FOR UPDATE",
                        schoolClass.get("term_id"));
        if (!actor.role().equals("admin") && "central".equals(mode(id(term.get("id")))))
            throw new BusinessException("本学期由管理员统一调课");
        database.one("SELECT id FROM classes WHERE id=? FOR UPDATE", classId);
        Map<String, Object> lesson = lessons.accessible(lessonId, true);
        if (!lesson.get("status").equals("scheduled") ||
                !Instant.parse(lesson.get("scheduled_at").toString()).isAfter(Instant.now()))
            throw new BusinessException("只能调整时间未到且尚未开始的课次");
        if (integer(body, "version", 0, Integer.MAX_VALUE)
                != ((Number) lesson.get("version")).intValue())
            throw new BusinessException("课次已被修改，请刷新后重试");
        String reason = text(body, "reason", 255), type = choice(body, "type", "move", "cancel");
        String key = text(body, "idempotencyKey", 160);
        if (preview && type.equals("cancel")) return;
        if (type.equals("cancel"))
            database.execute(
                    "UPDATE lesson_sessions SET status='cancelled',version=version+1 WHERE id=?",
                    lessonId);
        else {
            LocalDate date = LocalDate.parse(text(body, "date", 10));

            if (date.isBefore(LocalDate.parse(term.get("starts_on").toString()))
                    || date.isAfter(LocalDate.parse(term.get("ends_on").toString())))
                throw new BusinessException("调课日期超出学期范围");
            if (daysOff(id(term.get("id"))).containsKey(date.toString()))
                throw new BusinessException("该日期为学校停课日，请选择其他日期");
            Map<String, Object> period =
                    database.one(
                            "SELECT id,starts_at,ends_at FROM time_periods WHERE id=? AND"
                                    + " term_id=?",
                            id(body.get("periodId")),
                            term.get("id"));
            long roomId = id(body.get("roomId"));
            Map<String, Object> room =
                    database.one("SELECT kind FROM rooms WHERE id=? AND status='active'", roomId);
            LocalDateTime start = utc(date, period.get("starts_at")),
                    end = utc(date, period.get("ends_at"));
            if (start.isBefore(LocalDateTime.now(ZoneOffset.UTC)))
                throw new BusinessException("不能调到过去的时间");
            long teacherId = rule == null ? id(lesson.get("teacher_id")) : id(rule.get("teacherId"));
            try {
                conflictExcept(lessonId, classId, teacherId, roomId, start, end,exchangeId);
            } catch (BusinessException ex) {
                if (!preview || ex.getStatus() != HttpStatus.CONFLICT) throw ex;
                List<String> available = new ArrayList<>();
                for (var slot : database.list(
                        "SELECT label,starts_at,ends_at FROM time_periods WHERE term_id=? ORDER BY period_no",
                        term.get("id"))) {
                    var candidate = utc(date, slot.get("starts_at"));
                    if (!candidate.isAfter(LocalDateTime.now(ZoneOffset.UTC)) || candidate.equals(start))
                        continue;
                    try {
                        conflict(lessonId, classId, teacherId, roomId, candidate, utc(date, slot.get("ends_at")));
                        available.add(slot.get("label").toString());
                        if (available.size() == 3) break;
                    } catch (BusinessException collision) {
                        if (collision.getStatus() != HttpStatus.CONFLICT) throw collision;
                    }
                }
                throw new BusinessException(ex.getStatus(), ex.getMessage() +
                        (available.isEmpty() ? "。当天同地点暂无可选节次" :
                         "。当天同地点可尝试：" + String.join("、", available) + "，调整后请重新检查全部课次"));
            }
            if (preview) return;
            database.execute(
                    "UPDATE lesson_sessions SET"
                        + " lesson_date=?,period_id=?,scheduled_at=?,scheduled_ends_at=?,scheduled_room_id=?,actual_room_id=?,venue=?,teacher_id=?,version=version+1"
                        + " WHERE id=?",
                    date,
                    period.get("id"),
                    start,
                    end,
                    roomId,
                    roomId,
                    room.get("kind"),
                    teacherId,
                    lessonId);
        }
        Map<String, Object> after = new LinkedHashMap<>(lessons.accessible(lessonId, false));
        if (rule != null) after.put("scheduleRule",rule);
        database.insert(
                "timetable_adjustments",
                fields(
                        "lesson_id",
                        lessonId,
                        "type",
                        type,
                        "before_snapshot",
                        database.json(lesson),
                        "after_snapshot",
                        database.json(after),
                        "reason",
                        reason,
                        "idempotency_key",
                        key,
                        "created_by",
                        access.user().id()));
        if (actor.role().equals("admin")) venues.reconcile(classId, id(lesson.get("course_id")));
        else reconcileTeacherSchedule(actor.id(), classId, id(lesson.get("course_id")));
        access.audit("adjust", "lesson", lessonId);
    }
}
