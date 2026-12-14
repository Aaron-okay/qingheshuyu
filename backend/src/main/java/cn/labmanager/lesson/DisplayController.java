package cn.labmanager.lesson;

import static cn.labmanager.common.Values.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.schedule.ScheduleService;
import cn.labmanager.security.AccessControl;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class DisplayController {
    private static final int VALID_MINUTES = 90;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Database database;
    private final AccessControl access;
    private final LessonService lessons;

    public DisplayController(Database database, AccessControl access, LessonService lessons) {
        this.database = database;
        this.access = access;
        this.lessons = lessons;
    }

    public record Seat(String seatLabel, String deviceCode, String studentName,
                       double x, double y, double width, double height, double rotation) {}
    public record Selected(String name, String seatLabel) {}
    public record Projection(String className, int width, int height, boolean hasSeating,
                             List<Seat> seats, List<Selected> selected) {}
    public record Status(boolean active, String publishedRoundId) {}
    public record DisplayLink(String token, int expiresInSeconds) {}

    @PostMapping("/lessons/{lessonId}/display")
    @Transactional
    public ResponseEntity<DisplayLink> create(@PathVariable long lessonId) {
        requireRunning(lessons.accessible(lessonId, true));
        revokeDisplays(lessonId);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        database.insert(
                "display_sessions",
                fields("lesson_id", lessonId, "token_hash", ScheduleService.digest(token),
                        "expires_at", LocalDateTime.now(ZoneOffset.UTC).plusMinutes(VALID_MINUTES),
                        "published_state", "{}", "created_by", access.user().id()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new DisplayLink(token, VALID_MINUTES * 60));
    }

    @GetMapping("/lessons/{lessonId}/display")
    @Transactional(readOnly = true)
    public Status status(@PathVariable long lessonId) {
        var lesson = lessons.accessible(lessonId, false);
        var actor = access.user();
        if (!actor.role().equals("admin") && actor.id() != id(lesson.get("teacher_id")))
            throw new BusinessException(HttpStatus.FORBIDDEN, "只有授课教师可查看投屏状态");
        if (!"in_progress".equals(lesson.get("status"))) return new Status(false, null);
        var display = database.list(
                "SELECT " + publishedRoundSql() + " AS round_id FROM display_sessions d WHERE"
                        + " d.lesson_id=? AND d.revoked_at IS NULL AND d.expires_at>UTC_TIMESTAMP(3)"
                        + " ORDER BY d.id DESC LIMIT 1", lessonId);
        return display.isEmpty()
                ? new Status(false, null)
                : new Status(true, Objects.toString(display.get(0).get("round_id"), null));
    }

    @PutMapping("/lessons/{lessonId}/display/round")
    @Transactional
    public Status publishRound(@PathVariable long lessonId, @RequestBody Map<String, Object> body) {
        requireRunning(lessons.accessible(lessonId, true));
        if (!body.containsKey("roundId")) throw new BusinessException("请选择展示或隐藏本轮抽答");
        Long roundId = body.get("roundId") == null ? null : id(body.get("roundId"));
        if (roundId != null && database.count(
                "SELECT COUNT(*) FROM draw_rounds r WHERE r.id=? AND r.lesson_id=?"
                        + " AND r.status='active' AND r.id=(SELECT MAX(id) FROM draw_rounds"
                        + " WHERE lesson_id=? AND status='active')", roundId, lessonId, lessonId) == 0)
            throw new BusinessException(HttpStatus.CONFLICT, "仅可展示本节最新一轮抽答");
        var display = database.list(
                "SELECT id FROM display_sessions WHERE lesson_id=? AND revoked_at IS NULL"
                        + " AND expires_at>UTC_TIMESTAMP(3) ORDER BY id DESC LIMIT 1 FOR UPDATE", lessonId);
        if (display.isEmpty()) throw new BusinessException(HttpStatus.CONFLICT, "请先打开课堂投屏");
        database.execute("UPDATE display_sessions SET published_state=? WHERE id=?",
                roundId == null ? "{}" : database.json(Map.of("roundId", roundId.toString())),
                display.get(0).get("id"));
        return new Status(true, roundId == null ? null : roundId.toString());
    }

    @DeleteMapping("/lessons/{lessonId}/display")
    @Transactional
    public void revoke(@PathVariable long lessonId) {
        lessons.accessible(lessonId, true);
        revokeDisplays(lessonId);
    }

    private void revokeDisplays(long lessonId) {
        database.execute("UPDATE display_sessions SET revoked_at=UTC_TIMESTAMP(3),published_state=JSON_OBJECT()"
                + " WHERE lesson_id=? AND revoked_at IS NULL", lessonId);
    }

    private void requireRunning(Map<String, Object> lesson) {
        if (!"in_progress".equals(lesson.get("status")))
            throw new BusinessException(HttpStatus.CONFLICT, "只有进行中的课堂可以投屏");
    }

    private String publishedRoundSql() {
        String savedRound = "JSON_UNQUOTE(JSON_EXTRACT(d.published_state,'$.roundId'))";
        return "CASE WHEN " + savedRound + "=(SELECT CAST(MAX(r.id) AS CHAR) FROM draw_rounds r"
                + " WHERE r.lesson_id=d.lesson_id AND r.status='active') THEN " + savedRound + " END";
    }

    @GetMapping("/display/view")
    @Transactional(readOnly = true)
    public ResponseEntity<Projection> display(
            @RequestHeader(value = "X-Projection-Token", required = false) String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}"))
            throw new BusinessException(HttpStatus.NOT_FOUND, "投屏链接已失效");
        var credentials = database.list(
                "SELECT d.lesson_id,c.name AS class_name," + publishedRoundSql() + " AS round_id"
                        + " FROM display_sessions d JOIN lesson_sessions l ON l.id=d.lesson_id"
                        + " JOIN classes c ON c.id=l.class_id WHERE d.token_hash=? AND d.revoked_at IS NULL"
                        + " AND d.expires_at>UTC_TIMESTAMP(3) AND l.status='in_progress'", ScheduleService.digest(token));
        if (credentials.isEmpty()) throw new BusinessException(HttpStatus.NOT_FOUND, "投屏链接已失效");
        var credential = credentials.get(0);
        long lessonId = id(credential.get("lesson_id"));
        var layout = database.list(
                "SELECT layout.id,layout.width,layout.height FROM lesson_sessions l"
                        + " JOIN seating_plans p ON p.id=l.plan_id"
                        + " JOIN room_layout_versions layout ON layout.id=p.layout_version_id WHERE l.id=?", lessonId);
        List<Seat> seats = new ArrayList<>();
        int width = 960, height = 200;
        if (layout.isEmpty()) {
            var names = database.list("SELECT display_name_snapshot AS name FROM lesson_students WHERE lesson_id=? ORDER BY id", lessonId);
            for (int index = 0; index < names.size(); index++)
                seats.add(new Seat(null, null, Objects.toString(names.get(index).get("name")),
                        12 + (index % 6) * 158, 12 + (index / 6) * 64, 146, 52, 0));
            height = Math.max(80, ((names.size() + 5) / 6) * 64 + 12);
        } else {
            var size = layout.get(0);
            width = ((Number) size.get("width")).intValue();
            height = ((Number) size.get("height")).intValue();
            // Only the seat label is used from the snapshot. Neither the JSON nor staff DTO is returned.
            for (var row : database.list(
                    "SELECT item.label,item.device_code,item.x,item.y,item.width,item.height,item.rotation,"
                            + " COALESCE(moved.display_name_snapshot,s.display_name_snapshot) AS name FROM layout_items item"
                            + " LEFT JOIN lesson_students s ON s.lesson_id=? AND"
                            + " JSON_UNQUOTE(JSON_EXTRACT(s.seat_snapshot,'$.seat_label'))=item.label"
                            + " LEFT JOIN lesson_live_signals signal_row ON signal_row.seat_of=s.id"
                            + " LEFT JOIN lesson_students moved ON moved.id=signal_row.participant_id AND moved.lesson_id=s.lesson_id"
                            + " WHERE item.layout_version_id=? AND item.kind='seat' ORDER BY item.y,item.x,item.id",
                    lessonId, size.get("id"))) {
                seats.add(new Seat(Objects.toString(row.get("label")), Objects.toString(row.get("device_code"), null),
                        Objects.toString(row.get("name"), null), dimension(row, "x"), dimension(row, "y"),
                        dimension(row, "width"), dimension(row, "height"), dimension(row, "rotation")));
            }
        }
        var selected = credential.get("round_id") == null ? List.<Selected>of() : database.list(
                        "SELECT s.display_name_snapshot AS name,"
                                + " JSON_UNQUOTE(JSON_EXTRACT(COALESCE(target.seat_snapshot,s.seat_snapshot),'$.seat_label')) AS seat_label"
                                + " FROM draw_results r JOIN lesson_students s ON s.id=r.lesson_student_id"
                                + " LEFT JOIN lesson_live_signals v ON v.participant_id=s.id"
                                + " LEFT JOIN lesson_students target ON target.id=v.seat_of AND target.lesson_id=s.lesson_id"
                                + " WHERE r.lesson_id=? AND r.round_id=? AND r.status<>'voided' ORDER BY r.sequence",
                        lessonId, credential.get("round_id")).stream()
                .map(row -> new Selected(Objects.toString(row.get("name")), Objects.toString(row.get("seat_label"), null))).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer")
                .body(new Projection(Objects.toString(credential.get("class_name")), width, height, !layout.isEmpty(), seats, selected));
    }

    private double dimension(Map<String, Object> row, String key) {
        return row.get(key) instanceof Number value ? value.doubleValue() : 0;
    }
}
