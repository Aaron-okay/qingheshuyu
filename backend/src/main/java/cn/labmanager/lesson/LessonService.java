package cn.labmanager.lesson;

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
public class LessonService {
    private final Database database;
    private final AccessControl access;
    private final VenueService venues;
    private final DrawCandidatePolicy drawPolicy;

    public LessonService(
            Database database,
            AccessControl access,
            VenueService venues,
            DrawCandidatePolicy drawPolicy) {
        this.database = database;
        this.access = access;
        this.venues = venues;
        this.drawPolicy = drawPolicy;
    }

    public List<Map<String, Object>> lessons(String start, String end) {
        return listLessons(start, end, null, false);
    }

    public List<Map<String, Object>> timetable(String start, String end, long termId) {
        return listLessons(start, end, termId, true);
    }

    private List<Map<String, Object>> listLessons(String start, String end, Long termId, boolean timetable) {
        LocalDate startsOn = LocalDate.parse(start), endsOn = LocalDate.parse(end);
        if (endsOn.isBefore(startsOn)
                || java.time.temporal.ChronoUnit.DAYS.between(startsOn, endsOn) > 370)
            throw new BusinessException("查询日期范围不正确");
        List<Object> scope = new ArrayList<>(List.of(startsOn, endsOn));
        String constraints = "";
        if (termId != null) {
            constraints += " AND c.term_id=?";
            scope.add(termId);
        }
        var actor = access.user();
        if (timetable && !actor.role().equals("admin")) {
            constraints += " AND l.teacher_id=?";
            scope.add(actor.id());
        }
        return database.list(
                "SELECT"
                    + " l.id,l.class_id,l.course_id,l.teacher_id,COALESCE(l.actual_room_id,l.scheduled_room_id)"
                    + " room_id,l.origin_entry_id,EXISTS(SELECT 1 FROM timetable_adjustments a"
                    + " WHERE a.lesson_id=l.id AND a.status='applied' AND JSON_EXTRACT(a.after_snapshot,'$.scheduleRule') IS NULL)"
                    + " individually_adjusted,l.period_id,l.lesson_date,l.scheduled_at,l.scheduled_ends_at,l.status,l.venue,l.version,c.name"
                    + " class_name,course.name course_name,u.display_name teacher_name,room.name"
                    + " room_name,p.label period_label,r.result review_result FROM lesson_sessions"
                    + " l JOIN classes c ON c.id=l.class_id JOIN courses course ON"
                    + " course.id=l.course_id JOIN users u ON u.id=l.teacher_id LEFT JOIN rooms"
                    + " room ON room.id=COALESCE(l.actual_room_id,l.scheduled_room_id) LEFT JOIN"
                    + " time_periods p ON p.id=l.period_id LEFT JOIN lesson_reviews r ON"
                    + " r.lesson_id=l.id AND r.superseded_at IS NULL WHERE l.lesson_date BETWEEN ?"
                    + " AND ? AND "
                        + access.classFilter("l.class_id")
                        + constraints
                        + " ORDER BY l.scheduled_at,l.id",
                scope.toArray());
    }

    public Map<String, Object> accessible(long lessonId, boolean lock) {
        Map<String, Object> lesson =
                database.one(
                        "SELECT * FROM lesson_sessions WHERE id=?" + (lock ? " FOR UPDATE" : ""),
                        lessonId);
        access.classAccess(id(lesson.get("class_id")));
        if (lock) {
            var actor = access.user();
            if (!actor.role().equals("admin") && id(lesson.get("teacher_id")) != actor.id())
                throw new BusinessException(HttpStatus.FORBIDDEN, "只能操作由自己授课的课堂");
        }
        return lesson;
    }

    public Map<String, Object> detail(long lessonId) {
        Map<String, Object> lesson = accessible(lessonId, false);
        Map<String, Object> safe =
                database.one(
                        "SELECT"
                            + " l.id,l.class_id,l.course_id,l.teacher_id,l.plan_id,l.status,l.venue,l.lesson_date,l.started_at,l.ended_at,c.name"
                            + " class_name,course.name course_name,room.name room_name FROM"
                            + " lesson_sessions l JOIN classes c ON c.id=l.class_id JOIN courses"
                            + " course ON course.id=l.course_id LEFT JOIN rooms room ON"
                            + " room.id=COALESCE(l.actual_room_id,l.scheduled_room_id) WHERE"
                            + " l.id=?",
                        lessonId);
        return fields(
                "lesson",
                safe,
                "students",
                participants(lessonId),
                "layoutState",
                displayLayout(lessonId),
                "reviews",
                database.list(
                        "SELECT"
                            + " review.revision,review.result,review.reason,review.confirmed_at,review.superseded_at,account.display_name"
                            + " confirmed_by FROM lesson_reviews review JOIN users account ON"
                            + " account.id=review.confirmed_by WHERE review.lesson_id=? ORDER BY"
                            + " review.revision DESC",
                        lessonId),
                "draws",
                drawResults(lessonId),
                "drawRemaining",
                drawPolicy
                        .candidates(lessonId, LocalDate.parse(lesson.get("lesson_date").toString()))
                        .size(),
                "answers",
                database.list(
                        "SELECT"
                            + " a.id,a.lesson_student_id,a.prompt_snapshot,a.response_snapshot,a.result,a.knowledge_point,a.created_at,s.display_name_snapshot"
                            + " name FROM answer_records a JOIN lesson_students s ON"
                            + " s.id=a.lesson_student_id WHERE a.lesson_id=? AND a.voided_at IS"
                            + " NULL ORDER BY a.id DESC",
                        lessonId),
                "behaviors",
                database.list(
                        "SELECT"
                            + " b.id,b.lesson_student_id,b.type,b.description,b.occurred_at,s.display_name_snapshot"
                            + " name FROM behavior_events b LEFT JOIN lesson_students s ON"
                            + " s.id=b.lesson_student_id WHERE b.lesson_id=? AND b.voided_at IS"
                            + " NULL ORDER BY b.id DESC",
                        lessonId));
    }

    public Map<String, Object> displayLayout(long lessonId) {
        List<Map<String, Object>> layouts =
                database.list(
                        "SELECT layout.id,layout.width,layout.height FROM lesson_sessions lesson"
                                + " JOIN seating_plans plan ON plan.id=lesson.plan_id JOIN"
                                + " room_layout_versions layout ON layout.id=plan.layout_version_id"
                                + " WHERE lesson.id=?",
                        lessonId);
        if (layouts.isEmpty()) return fields("layout", null, "items", List.of());
        Map<String, Object> layout = layouts.get(0);
        return fields(
                "layout",
                layout,
                "items",
                database.list(
                        "SELECT id,item_key,kind,label,device_code,x,y,width,height,rotation,usable FROM"
                                + " layout_items WHERE layout_version_id=? ORDER BY y,x,id",
                        layout.get("id")));
    }

    public List<Map<String, Object>> participants(long lessonId) {
        List<Map<String, Object>> students =
                database.list(
                        "SELECT id,student_id,display_name_snapshot name,seat_snapshot FROM"
                                + " lesson_students WHERE lesson_id=? ORDER BY id",
                        lessonId);
        for (Map<String, Object> student : students) {
            Object snapshot = student.remove("seat_snapshot");
            student.put("seat", snapshot == null ? null : database.parse(snapshot.toString()));
        }
        return students;
    }

    public List<Map<String, Object>> drawResults(long lessonId) {
        List<Map<String, Object>> results =
                database.list(
                        "SELECT"
                            + " result.id,result.round_id,result.lesson_student_id,result.sequence,result.status,s.display_name_snapshot"
                            + " name,JSON_UNQUOTE(JSON_EXTRACT(s.seat_snapshot,'$.seat_label'))"
                            + " seat_label, COALESCE(note.marked,0)"
                            + " marked,note.note,COALESCE(note.revision,0) revision FROM"
                            + " draw_results result JOIN draw_rounds round ON"
                            + " round.id=result.round_id JOIN lesson_students s ON"
                            + " s.id=result.lesson_student_id LEFT JOIN lesson_draw_notes note ON"
                            + " note.lesson_student_id=result.lesson_student_id AND"
                            + " note.lesson_id=result.lesson_id WHERE result.lesson_id=? AND"
                            + " round.status='active' ORDER BY result.round_id"
                            + " DESC,result.sequence",
                        lessonId);
        for (Map<String, Object> result : results) {
            Object marked = result.get("marked");
            result.put(
                    "marked",
                    Boolean.TRUE.equals(marked)
                            || (marked instanceof Number number && number.intValue() != 0));
        }
        return results;
    }

    @Transactional
    public long create(Map<String, Object> body) {
        long classId = id(body.get("classId"));
        access.classAccess(classId);
        var schoolClass = database.one("SELECT term_id FROM classes WHERE id=? FOR UPDATE", classId);
        LocalDate day = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        if (database.count(
                "SELECT COUNT(*) FROM system_settings WHERE setting_key=? AND JSON_CONTAINS_PATH(value,'one',?)",
                "schedule.days-off." + schoolClass.get("term_id"), "$.\"" + day + "\"") != 0)
            throw new BusinessException("今天是学校停课日，不能临时开课");
        long courseId = id(body.get("courseId")), roomId = id(body.get("roomId"));
        database.one("SELECT id FROM courses WHERE id=? AND status='active'", courseId);
        Map<String, Object> room =
                database.one("SELECT kind FROM rooms WHERE id=? AND status='active'", roomId);
        LocalDateTime start = LocalDateTime.now(ZoneOffset.UTC);
        return database.insert(
                "lesson_sessions",
                fields(
                        "class_id",
                        classId,
                        "course_id",
                        courseId,
                        "teacher_id",
                        access.user().id(),
                        "lesson_date",
                                day,
                        "scheduled_at",
                        start,
                        "scheduled_ends_at",
                        start.plusMinutes(45),
                        "scheduled_room_id",
                        roomId,
                        "actual_room_id",
                        roomId,
                        "venue",
                        room.get("kind"),
                        "created_by",
                        access.user().id()));
    }

    @Transactional
    public void start(long lessonId) {
        Map<String, Object> observed = accessible(lessonId, false);
        long classId = id(observed.get("class_id"));
        database.one("SELECT id FROM users WHERE id=? FOR UPDATE", observed.get("teacher_id"));
        database.one("SELECT id FROM classes WHERE id=? FOR UPDATE", classId);
        Map<String, Object> lesson = accessible(lessonId, true);
        if (lesson.get("status").equals("in_progress")) return;
        if (!lesson.get("status").equals("scheduled")) throw new BusinessException("该课次无法开始");
        if (database.count(
                        "SELECT COUNT(*) FROM lesson_sessions WHERE class_id=? AND"
                                + " status='in_progress'",
                        classId)
                > 0) throw new BusinessException("本班已有进行中的课堂，请先结束");
        if (database.count(
                        "SELECT COUNT(*) FROM class_enrollments e JOIN students s ON"
                                + " s.id=e.student_id WHERE e.class_id=? AND e.left_at IS NULL AND"
                                + " s.status='active'",
                        classId)
                == 0) throw new BusinessException("请先为班级导入学生名单");
        venues.applyAtStart(lesson);
        lesson = accessible(lessonId, true);
        if (lesson.get("actual_room_id") != null)
            database.one(
                    "SELECT id FROM rooms WHERE id=? AND status='active' FOR UPDATE",
                    lesson.get("actual_room_id"));
        if (database.count(
                        "SELECT COUNT(*) FROM lesson_sessions WHERE id<>? AND status='in_progress'"
                                + " AND (teacher_id=? OR actual_room_id=?)",
                        lessonId,
                        lesson.get("teacher_id"),
                        lesson.get("actual_room_id"))
                > 0) throw new BusinessException("教师或地点已有正在进行的课堂，请先结束");
        List<Map<String, Object>> plans =
                lesson.get("venue").equals("lab")
                        ? database.list(
                                "SELECT p.id,p.layout_version_id FROM seating_plans p JOIN"
                                    + " room_layout_versions layout ON"
                                    + " layout.id=p.layout_version_id WHERE p.class_id=? AND"
                                    + " layout.room_id=? AND layout.status='published' AND"
                                    + " layout.version=(SELECT MAX(current_layout.version) FROM"
                                    + " room_layout_versions current_layout WHERE"
                                    + " current_layout.room_id=layout.room_id AND"
                                    + " current_layout.status='published') AND p.status='published'"
                                    + " ORDER BY p.version DESC LIMIT 1",
                                classId,
                                lesson.get("actual_room_id"))
                        : List.of();
        if (lesson.get("venue").equals("lab") && plans.isEmpty())
            throw new BusinessException("请先按此机房的当前布局，重新编排并发布该班座位");
        Long planId = plans.isEmpty() ? null : id(plans.get(0).get("id"));
        if (planId != null
                && database.count(
                                "SELECT COUNT(*) FROM seating_assignments a JOIN layout_items i ON"
                                        + " i.id=a.layout_item_id JOIN room_layout_versions v ON"
                                        + " v.id=i.layout_version_id JOIN room_devices d ON"
                                        + " d.room_id=v.room_id AND d.item_key=i.item_key WHERE"
                                        + " a.plan_id=? AND d.fault_status='fault'",
                                planId)
                        > 0) throw new BusinessException("有学生被安排在故障机位，请先在座位编排中调整并发布");
        List<Map<String, Object>> students =
                database.list(
                        "SELECT s.id,s.name FROM class_enrollments e JOIN students s ON"
                                + " s.id=e.student_id WHERE e.class_id=? AND e.left_at IS NULL AND"
                                + " s.status='active' ORDER BY e.id",
                        classId);
        for (Map<String, Object> student : students) {
            Map<String, Object> snapshot = null;
            if (planId != null) {
                List<Map<String, Object>> seats =
                        database.list(
                                "SELECT item.label"
                                    + " seat_label,item.device_code,item.x,item.y,item.width,item.height"
                                    + " FROM seating_assignments assignment JOIN layout_items item"
                                    + " ON item.id=assignment.layout_item_id WHERE"
                                    + " assignment.plan_id=? AND assignment.student_id=?",
                                planId,
                                student.get("id"));
                if (seats.isEmpty()) throw new BusinessException("名单已有变动，请重新编排并发布座位");
                snapshot = seats.get(0);
            }
            database.insert(
                    "lesson_students",
                    fields(
                            "lesson_id",
                            lessonId,
                            "student_id",
                            student.get("id"),
                            "display_name_snapshot",
                            student.get("name"),
                            "seat_snapshot",
                            snapshot == null ? null : database.json(snapshot)));
        }
        database.execute(
                "UPDATE lesson_sessions SET"
                    + " status='in_progress',started_at=UTC_TIMESTAMP(3),plan_id=?,version=version+1"
                    + " WHERE id=?",
                planId,
                lessonId);
        access.audit("start", "lesson", lessonId);
    }

    private Map<String, Object> active(long lessonId) {
        Map<String, Object> lesson = accessible(lessonId, true);
        if (!lesson.get("status").equals("in_progress"))
            throw new BusinessException("请先开始课堂，已结束的课堂不能再新增记录");
        return lesson;
    }

    @Transactional
    public Map<String, Object> draw(long lessonId, Map<String, Object> body) {
        Map<String, Object> lesson = active(lessonId);
        int count = integer(body, "count", 1, 100);
        String key = text(body, "idempotencyKey", 160);
        List<Map<String, Object>> existing =
                database.list("SELECT id,lesson_id FROM draw_rounds WHERE idempotency_key=?", key);
        if (!existing.isEmpty()) {
            if (id(existing.get(0).get("lesson_id")) != lessonId)
                throw new BusinessException("抽取请求无效");
            return fields(
                    "roundId",
                    existing.get(0).get("id"),
                    "results",
                    drawResults(lessonId).stream()
                            .filter(
                                    result ->
                                            result.get("round_id")
                                                    .equals(existing.get(0).get("id")))
                            .toList());
        }
        if (body.containsKey("mode") && !"no_repeat".equals(body.get("mode")))
            throw new BusinessException("本节课固定不重复抽取");
        List<Map<String, Object>> candidates =
                drawPolicy.candidates(
                        lessonId, LocalDate.parse(lesson.get("lesson_date").toString()));
        if (candidates.size() < count)
            throw new BusinessException("可抽取学生仅剩 " + candidates.size() + " 人，请减少抽取人数");
        long roundId =
                database.insert(
                        "draw_rounds",
                        fields(
                                "lesson_id",
                                lessonId,
                                "mode",
                                "no_repeat",
                                "requested_count",
                                count,
                                "candidate_snapshot",
                                database.json(
                                        candidates.stream()
                                                .map(student -> student.get("id"))
                                                .toList()),
                                "policy_version",
                                "v2-private-no-repeat",
                                "idempotency_key",
                                key,
                                "created_by",
                                access.user().id()));
        Collections.shuffle(candidates, new java.security.SecureRandom());
        for (int i = 0; i < count; i++)
            database.insert(
                    "draw_results",
                    fields(
                            "round_id",
                            roundId,
                            "lesson_id",
                            lessonId,
                            "lesson_student_id",
                            candidates.get(i).get("id"),
                            "sequence",
                            i + 1));
        return fields(
                "roundId",
                Long.toString(roundId),
                "results",
                drawResults(lessonId).stream()
                        .filter(result -> result.get("round_id").equals(Long.toString(roundId)))
                        .toList());
    }

    @Transactional
    public long answer(long lessonId, Map<String, Object> body) {
        active(lessonId);
        long participantId = id(body.get("lessonStudentId"));
        Map<String, Object> student =
                database.one(
                        "SELECT student_id FROM lesson_students WHERE id=? AND lesson_id=?",
                        participantId,
                        lessonId);
        Long drawId = optionalId(body.get("drawResultId")),
                behaviorId = optionalId(body.get("behaviorId"));
        if (drawId != null) {
            database.one(
                    "SELECT id FROM draw_results WHERE id=? AND lesson_student_id=? AND lesson_id=?"
                            + " AND status='selected'",
                    drawId,
                    participantId,
                    lessonId);
            database.execute("UPDATE draw_results SET status='answered' WHERE id=?", drawId);
        }
        if (behaviorId != null)
            database.one(
                    "SELECT id FROM behavior_events WHERE id=? AND lesson_student_id=? AND"
                            + " lesson_id=? AND voided_at IS NULL",
                    behaviorId,
                    participantId,
                    lessonId);
        String result =
                choice(body, "result", "correct", "partial", "incorrect", "no_answer", "unclear");
        long answerId =
                database.insert(
                        "answer_records",
                        fields(
                                "lesson_student_id",
                                participantId,
                                "lesson_id",
                                lessonId,
                                "draw_result_id",
                                drawId,
                                "source",
                                drawId == null ? "teacher_selected" : "random_draw",
                                "prompt_snapshot",
                                text(body, "prompt", 2000),
                                "response_snapshot",
                                optionalText(body, "response", 2000),
                                "result",
                                result,
                                "knowledge_point",
                                optionalText(body, "knowledgePoint", 120),
                                "recorded_by",
                                access.user().id()));
        if (result.equals("incorrect") || result.equals("no_answer")) {
            String followupContent = optionalText(body, "followupContent", 2000);
            if (followupContent == null) followupContent = "重新梳理本题知识点，完成一次订正并向老师说明思路。";
            long taskId =
                    database.insert(
                            "followup_tasks",
                            fields(
                                    "lesson_student_id",
                                    participantId,
                                    "student_id",
                                    student.get("student_id"),
                                    "source_answer_id",
                                    answerId,
                                    "source_behavior_id",
                                    behaviorId,
                                    "type",
                                    "correction",
                                    "content",
                                    followupContent,
                                    "dedup_key",
                                    "answer-" + answerId,
                                    "created_by",
                                    access.user().id()));
            database.execute(
                    "INSERT INTO followup_task_logs(task_id,action,note,actor_id,occurred_at)"
                            + " VALUES(?,'created','答题错误生成待教师确认的订正任务',?,UTC_TIMESTAMP(3))",
                    taskId,
                    access.user().id());
        }
        access.audit("record_answer", "answer", answerId);
        return answerId;
    }

    @Transactional
    public long behavior(long lessonId, Map<String, Object> body) {
        active(lessonId);
        Long participantId = optionalId(body.get("lessonStudentId"));
        if (participantId != null)
            database.one(
                    "SELECT id FROM lesson_students WHERE id=? AND lesson_id=?",
                    participantId,
                    lessonId);
        return database.insert(
                "behavior_events",
                fields(
                        "lesson_id",
                        lessonId,
                        "lesson_student_id",
                        participantId,
                        "type",
                        choice(
                                body,
                                "type",
                                "talking",
                                "disruption",
                                "off_task",
                                "device_misuse",
                                "positive",
                                "recovered",
                                "other"),
                        "description",
                        text(body, "description", 2000),
                        "occurred_at",
                        LocalDateTime.now(ZoneOffset.UTC),
                        "recorded_by",
                        access.user().id()));
    }

    @Transactional
    public long review(long lessonId, Map<String, Object> body) {
        Map<String, Object> observed = accessible(lessonId, false);
        database.one("SELECT id FROM classes WHERE id=? FOR UPDATE", observed.get("class_id"));
        Map<String, Object> lesson = accessible(lessonId, true);
        if (!List.of("in_progress", "completed").contains(lesson.get("status")))
            throw new BusinessException("只能评价进行中或已结束的课堂");
        String result = choice(body, "result", "good", "reminded", "failed"),
                reason = optionalText(body, "reason", 2000);
        if (result.equals("failed") && reason == null) throw new BusinessException("未通过时请填写原因");
        long classId = id(lesson.get("class_id")), courseId = id(lesson.get("course_id"));
        List<Map<String, Object>> prior =
                database.list(
                        "SELECT id FROM lesson_reviews WHERE lesson_id=? AND superseded_at IS NULL"
                                + " FOR UPDATE",
                        lessonId);
        for (Map<String, Object> previous : prior) {
            List<Map<String, Object>> assigned =
                    database.list(
                            "SELECT target_lesson_id FROM venue_actions WHERE source_review_id=?"
                                    + " AND status='assigned'",
                            previous.get("id"));
            for (Map<String, Object> action : assigned)
                database.execute(
                        "UPDATE lesson_sessions l LEFT JOIN rooms room ON"
                            + " room.id=l.scheduled_room_id SET"
                            + " l.actual_room_id=l.scheduled_room_id,l.venue=COALESCE(room.kind,'lab')"
                            + " WHERE l.id=? AND l.status='scheduled'",
                        action.get("target_lesson_id"));
            database.execute(
                    "UPDATE venue_actions SET status='revoked',override_reason=? WHERE"
                            + " source_review_id=?",
                    reason,
                    previous.get("id"));
            database.execute(
                    "UPDATE lesson_reviews SET superseded_at=UTC_TIMESTAMP(3) WHERE id=?",
                    previous.get("id"));
        }
        long revision =
                database.count(
                        "SELECT COALESCE(MAX(revision),0)+1 FROM lesson_reviews WHERE lesson_id=?",
                        lessonId);
        long reviewId =
                database.insert(
                        "lesson_reviews",
                        fields(
                                "lesson_id",
                                lessonId,
                                "class_id",
                                classId,
                                "course_id",
                                courseId,
                                "revision",
                                revision,
                                "result",
                                result,
                                "reason",
                                reason,
                                "criteria_snapshot",
                                database.json(fields("policy", "teacher-confirmed-v1")),
                                "confirmed_by",
                                access.user().id(),
                                "confirmed_at",
                                LocalDateTime.now(ZoneOffset.UTC)));
        database.execute(
                "UPDATE lesson_sessions SET"
                    + " status='completed',ended_at=COALESCE(ended_at,UTC_TIMESTAMP(3)),version=version+1"
                    + " WHERE id=?",
                lessonId);
        database.execute(
                "UPDATE display_sessions SET revoked_at=UTC_TIMESTAMP(3),published_state=JSON_OBJECT()"
                        + " WHERE lesson_id=? AND revoked_at IS NULL", lessonId);
        database.execute(
                "UPDATE venue_actions SET status='fulfilled',fulfilled_at=UTC_TIMESTAMP(3) WHERE"
                        + " target_lesson_id=? AND status='assigned'",
                lessonId);
        if (result.equals("failed") && SchoolDisciplinePolicy.classroomRequired(database))
            database.insert(
                    "venue_actions",
                    fields(
                            "source_review_id",
                            reviewId,
                            "class_id",
                            classId,
                            "course_id",
                            courseId));
        venues.reconcile(classId, courseId);
        access.audit("confirm_review", "lesson", lessonId);
        return reviewId;
    }
}
