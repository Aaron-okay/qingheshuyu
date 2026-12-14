package cn.labmanager.lesson;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;

import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class VenueService {
    private final Database database;

    public VenueService(Database database) {
        this.database = database;
    }

    public void reconcile(long classId, long courseId) {
        // Always recompute from actual future lessons so cancellation and moving a lesson cannot
        // consume a restriction.
        List<Map<String, Object>> actions =
                database.list(
                        "SELECT a.id,a.target_lesson_id,src.id source_lesson_id FROM venue_actions"
                            + " a JOIN lesson_reviews r ON r.id=a.source_review_id JOIN"
                            + " lesson_sessions src ON src.id=r.lesson_id WHERE a.class_id=? AND"
                            + " a.course_id=? AND a.status IN ('pending','assigned') ORDER BY"
                            + " r.confirmed_at,a.id FOR UPDATE",
                        classId,
                        courseId);
        for (Map<String, Object> action : actions) {
            if (action.get("target_lesson_id") != null) {
                database.execute(
                        "UPDATE lesson_sessions l LEFT JOIN rooms room ON"
                            + " room.id=l.scheduled_room_id SET"
                            + " l.actual_room_id=l.scheduled_room_id,l.venue=COALESCE(room.kind,'lab')"
                            + " WHERE l.id=? AND l.status='scheduled'",
                        action.get("target_lesson_id"));
            }
            database.execute(
                    "UPDATE venue_actions SET target_lesson_id=NULL,status='pending' WHERE id=?",
                    action.get("id"));
        }
        Set<Long> reserved = new HashSet<>();
        for (Map<String, Object> action : actions) {
            List<Map<String, Object>> candidates =
                    database.list(
                            "SELECT l.id,l.scheduled_at,l.scheduled_ends_at FROM lesson_sessions l"
                                + " JOIN classes target_class ON target_class.id=l.class_id JOIN"
                                + " lesson_sessions source ON source.id=? JOIN classes source_class"
                                + " ON source_class.id=source.class_id WHERE l.class_id=? AND"
                                + " l.course_id=? AND l.status='scheduled' AND"
                                + " target_class.term_id=source_class.term_id AND l.id<>source.id"
                                + " AND l.scheduled_at>=COALESCE(source.scheduled_ends_at,source.ended_at,source.started_at)"
                                + " ORDER BY l.scheduled_at,l.id",
                            action.get("source_lesson_id"),
                            classId,
                            courseId);
            Map<String, Object> target =
                    candidates.stream()
                            .filter(candidate -> !reserved.contains(id(candidate.get("id"))))
                            .findFirst()
                            .orElse(null);
            if (target == null) continue;
            reserved.add(id(target.get("id")));
            List<Map<String, Object>> classrooms =
                    database.list(
                            "SELECT room.id FROM rooms room WHERE room.kind='classroom' AND"
                                + " room.status='active' AND NOT EXISTS (SELECT 1 FROM"
                                + " lesson_sessions other WHERE other.id<>? AND"
                                + " other.status<>'cancelled' AND"
                                + " COALESCE(other.actual_room_id,other.scheduled_room_id)=room.id"
                                + " AND other.scheduled_at<? AND other.scheduled_ends_at>?) ORDER"
                                + " BY room.id LIMIT 1",
                            target.get("id"),
                            target.get("scheduled_ends_at"),
                            target.get("scheduled_at"));
            if (classrooms.isEmpty()) continue;
            database.execute(
                    "UPDATE venue_actions SET target_lesson_id=?,status='assigned' WHERE id=?",
                    target.get("id"),
                    action.get("id"));
            database.execute(
                    "UPDATE lesson_sessions SET venue='classroom',actual_room_id=? WHERE id=?",
                    classrooms.get(0).get("id"),
                    target.get("id"));
        }
    }

    public void applyAtStart(Map<String, Object> lesson) {
        long classId = id(lesson.get("class_id")), courseId = id(lesson.get("course_id"));
        reconcile(classId, courseId);
        if (database.count(
                                "SELECT COUNT(*) FROM venue_actions WHERE class_id=? AND"
                                    + " course_id=? AND status IN ('pending','assigned')",
                                classId,
                                courseId)
                        > 0
                && database.count(
                                "SELECT COUNT(*) FROM venue_actions WHERE target_lesson_id=? AND"
                                    + " status='assigned'",
                                lesson.get("id"))
                        == 0) {
            List<Map<String, Object>> rooms =
                    database.list(
                            "SELECT id FROM rooms WHERE kind='classroom' AND status='active' ORDER"
                                + " BY id LIMIT 1");
            if (rooms.isEmpty()) throw new BusinessException("本班下次课需在普通教室进行，请先在系统设置添加教室");
            Map<String, Object> action =
                    database.one(
                            "SELECT id,target_lesson_id FROM venue_actions WHERE class_id=? AND"
                                + " course_id=? AND status IN ('pending','assigned') ORDER BY id"
                                + " LIMIT 1 FOR UPDATE",
                            classId,
                            courseId);
            if (action.get("target_lesson_id") != null)
                database.execute(
                        "UPDATE lesson_sessions l LEFT JOIN rooms room ON"
                            + " room.id=l.scheduled_room_id SET"
                            + " l.actual_room_id=l.scheduled_room_id,l.venue=COALESCE(room.kind,'lab')"
                            + " WHERE l.id=? AND l.status='scheduled'",
                        action.get("target_lesson_id"));
            database.execute(
                    "UPDATE venue_actions SET target_lesson_id=?,status='assigned' WHERE id=?",
                    lesson.get("id"),
                    action.get("id"));
            database.execute(
                    "UPDATE lesson_sessions SET venue='classroom',actual_room_id=? WHERE id=?",
                    rooms.get(0).get("id"),
                    lesson.get("id"));
        }
    }
}
