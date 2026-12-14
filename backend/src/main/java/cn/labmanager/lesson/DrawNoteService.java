package cn.labmanager.lesson;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

@Service
public class DrawNoteService {
    private final Database database;
    private final AccessControl access;
    private final LessonService lessons;

    public DrawNoteService(Database database, AccessControl access, LessonService lessons) {
        this.database = database;
        this.access = access;
        this.lessons = lessons;
    }

    @Transactional
    public Map<String, Object> save(long lessonId, long resultId, Map<String, Object> body) {
        Map<String, Object> lesson = lessons.accessible(lessonId, true);
        if (!List.of("in_progress", "completed").contains(lesson.get("status")))
            throw new BusinessException("只能为已经开始的课堂保存抽答备注");
        Map<String, Object> result =
                database.one(
                        "SELECT result.lesson_student_id FROM draw_results result JOIN draw_rounds"
                                + " round ON round.id=result.round_id WHERE result.id=? AND"
                                + " result.lesson_id=? AND result.status<>'voided' AND"
                                + " round.status='active'",
                        resultId,
                        lessonId);
        if (!(body.get("marked") instanceof Boolean marked))
            throw new BusinessException("请选择是否需要关注");
        if (body.get("note") != null && !(body.get("note") instanceof String))
            throw new BusinessException("备注必须是文字");
        String note = optionalText(body, "note", 1000);
        int revision = integer(body, "revision", 0, Integer.MAX_VALUE - 1);
        long participantId = id(result.get("lesson_student_id"));
        List<Map<String, Object>> existing =
                database.list(
                        "SELECT revision,marked FROM lesson_draw_notes WHERE lesson_student_id=?"
                                + " AND lesson_id=?",
                        participantId,
                        lessonId);
        int currentRevision =
                existing.isEmpty() ? 0 : ((Number) existing.get(0).get("revision")).intValue();
        if (currentRevision != revision)
            throw new BusinessException(HttpStatus.CONFLICT, "抽答备注已被更新，请核对最新记录后再保存");
        boolean previouslyMarked =
                !existing.isEmpty() && markedValue(existing.get(0).get("marked"));
        long actorId = access.user().id();
        if (existing.isEmpty()) {
            database.insert(
                    "lesson_draw_notes",
                    fields(
                            "lesson_id",
                            lessonId,
                            "lesson_student_id",
                            participantId,
                            "marked",
                            marked,
                            "note",
                            note,
                            "revision",
                            1,
                            "updated_by",
                            actorId));
        } else {
            int changed =
                    database.execute(
                            "UPDATE lesson_draw_notes SET"
                                    + " marked=?,note=?,revision=revision+1,updated_by=? WHERE"
                                    + " lesson_student_id=? AND lesson_id=? AND revision=?",
                            marked,
                            note,
                            actorId,
                            participantId,
                            lessonId,
                            revision);
            if (changed != 1) throw new BusinessException(HttpStatus.CONFLICT, "抽答备注已被更新，请重新核对");
        }
        database.insert(
                "lesson_draw_note_events",
                fields(
                        "lesson_id", lessonId,
                        "lesson_student_id", participantId,
                        "revision", revision + 1,
                        "marked", marked,
                        "note", note,
                        "event_type", eventType(previouslyMarked, marked),
                        "actor_id", actorId,
                        "occurred_at", LocalDateTime.now(ZoneOffset.UTC)));
        access.audit("update_draw_note", "lesson_student", participantId);
        return fields("marked", marked, "note", note, "revision", revision + 1);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(long lessonId, long resultId) {
        lessons.accessible(lessonId, false);
        Map<String, Object> result =
                database.one(
                        "SELECT lesson_student_id FROM draw_results WHERE id=? AND lesson_id=?",
                        resultId,
                        lessonId);
        List<Map<String, Object>> history =
                database.list(
                        "SELECT"
                            + " event.id,event.revision,event.marked,event.note,event.event_type,event.occurred_at,actor.display_name"
                            + " actor_name FROM lesson_draw_note_events event JOIN users actor ON"
                            + " actor.id=event.actor_id WHERE event.lesson_id=? AND"
                            + " event.lesson_student_id=? ORDER BY event.occurred_at DESC,event.id"
                            + " DESC",
                        lessonId,
                        result.get("lesson_student_id"));
        for (Map<String, Object> event : history)
            event.put("marked", markedValue(event.get("marked")));
        return history;
    }

    static boolean markedValue(Object value) {
        return Boolean.TRUE.equals(value)
                || (value instanceof Number number && number.intValue() != 0);
    }

    static String eventType(boolean previouslyMarked, boolean marked) {
        if (!previouslyMarked && marked) return "marked";
        if (previouslyMarked && !marked) return "unmarked";
        return "updated";
    }
}
