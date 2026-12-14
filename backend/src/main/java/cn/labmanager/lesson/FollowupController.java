package cn.labmanager.lesson;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/followups")
public class FollowupController {
    private final Database database;
    private final AccessControl access;

    public FollowupController(Database database, AccessControl access) {
        this.database = database;
        this.access = access;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return database.list(
                "SELECT"
                    + " task.id,task.lesson_student_id,task.source_answer_id,task.source_behavior_id,task.type,task.content,task.due_at,task.status,task.version,task.review_note,s.display_name_snapshot"
                    + " name,c.name class_name,l.lesson_date,a.prompt_snapshot,a.result"
                    + " answer_result,b.description behavior_description FROM followup_tasks task"
                    + " JOIN lesson_students s ON s.id=task.lesson_student_id JOIN lesson_sessions"
                    + " l ON l.id=s.lesson_id JOIN classes c ON c.id=l.class_id LEFT JOIN"
                    + " answer_records a ON a.id=task.source_answer_id LEFT JOIN behavior_events b"
                    + " ON b.id=task.source_behavior_id WHERE "
                        + access.classFilter("l.class_id")
                        + " ORDER BY task.id DESC LIMIT 1000");
    }

    @GetMapping("/{taskId}/logs")
    public List<Map<String, Object>> logs(@PathVariable long taskId) {
        Map<String, Object> task =
                database.one(
                        "SELECT l.class_id FROM followup_tasks task JOIN lesson_students s ON"
                            + " s.id=task.lesson_student_id JOIN lesson_sessions l ON"
                            + " l.id=s.lesson_id WHERE task.id=?",
                        taskId);
        access.classAccess(id(task.get("class_id")));
        return database.list(
                "SELECT log.action,log.note,log.occurred_at,u.display_name actor_name FROM"
                    + " followup_task_logs log JOIN users u ON u.id=log.actor_id WHERE"
                    + " log.task_id=? ORDER BY log.id",
                taskId);
    }

    @PostMapping("/{taskId}/transition")
    @Transactional
    public void transition(@PathVariable long taskId, @RequestBody Map<String, Object> body) {
        Map<String, Object> task =
                database.one(
                        "SELECT task.status,task.version,l.class_id FROM followup_tasks task JOIN"
                            + " lesson_students s ON s.id=task.lesson_student_id JOIN"
                            + " lesson_sessions l ON l.id=s.lesson_id WHERE task.id=? FOR UPDATE",
                        taskId);
        access.classAccess(id(task.get("class_id")));
        if (integer(body, "version", 0, Integer.MAX_VALUE)
                != ((Number) task.get("version")).intValue())
            throw new BusinessException("任务已被修改，请刷新后重试");
        String
                status =
                        choice(
                                body,
                                "status",
                                "todo",
                                "submitted",
                                "completed",
                                "cancelled",
                                "exempted"),
                previous = task.get("status").toString();
        boolean allowed =
                switch (previous) {
                    case "pending_confirmation" ->
                            Set.of("todo", "cancelled", "exempted").contains(status);
                    case "todo" ->
                            Set.of("submitted", "completed", "cancelled", "exempted")
                                    .contains(status);
                    case "submitted" ->
                            Set.of("completed", "todo", "cancelled", "exempted").contains(status);
                    case "completed", "cancelled", "exempted" -> status.equals("todo");
                    default -> false;
                };
        if (!allowed) throw new BusinessException("任务状态转换无效");
        String note = optionalText(body, "note", 2000);
        if (Set.of("exempted", "cancelled").contains(status) && note == null)
            throw new BusinessException("取消或豁免任务时请填写原因");
        String content = optionalText(body, "content", 2000);
        String dueText = optionalText(body, "dueAt", 40);
        LocalDateTime due =
                dueText == null
                        ? null
                        : LocalDateTime.ofInstant(Instant.parse(dueText), ZoneOffset.UTC);
        database.execute(
                "UPDATE followup_tasks SET"
                    + " status=?,content=COALESCE(?,content),due_at=COALESCE(?,due_at),reviewed_by=?,reviewed_at=UTC_TIMESTAMP(3),review_note=?,version=version+1"
                    + " WHERE id=?",
                status,
                content,
                due,
                access.user().id(),
                note,
                taskId);
        String action =
                status.equals("todo")
                        ? (previous.equals("pending_confirmation") ? "confirmed" : "reopened")
                        : (status.equals("completed") ? "reviewed" : status);
        database.execute(
                "INSERT INTO followup_task_logs(task_id,action,note,actor_id,occurred_at)"
                    + " VALUES(?,?,?,?,UTC_TIMESTAMP(3))",
                taskId,
                action,
                note,
                access.user().id());
        access.audit("transition", "followup", taskId);
    }
}
