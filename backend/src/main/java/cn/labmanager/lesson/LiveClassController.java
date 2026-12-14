package cn.labmanager.lesson;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.util.*;
import org.springframework.boot.CommandLineRunner;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class LiveClassController implements CommandLineRunner {
  private final Database db;
  private final AccessControl access;
  private final LessonService lessons;

  public LiveClassController(Database db, AccessControl access, LessonService lessons) {
    this.db = db;
    this.access = access;
    this.lessons = lessons;
  }

  @Override
  public void run(String... args) throws java.io.IOException {
    var resource = new org.springframework.core.io.ClassPathResource("lesson_live.sql");
    for (String statement :
        resource.getContentAsString(java.nio.charset.StandardCharsets.UTF_8).split(";")) {
      if (statement.isBlank()) continue;
      var table =
          java.util.regex.Pattern.compile("CREATE TABLE IF NOT EXISTS ([a-z_]+)")
              .matcher(statement.strip());
      if (!table.lookingAt()) throw new IllegalStateException("Unexpected live migration");
      if (db.count(
              "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND"
                  + " table_name=?",
              table.group(1))
          == 0) db.execute(statement);
    }
  }

  public record Change(long id, long revision, String action) {}

  public record Swap(long first, long second, long firstSeat, long secondSeat) {}

  private static BusinessException stale() {
    return new BusinessException(HttpStatus.CONFLICT, "课堂状态已更新，请刷新后重试");
  }

  // Only a current roster member can announce presence or change their own signal.
  @PostMapping("/student-assessment/live")
  @Transactional
  public Object student(@RequestBody Change change) {
    var rows =
        db.list(
            """
SELECT s.id,l.id lesson_id,c.name course
FROM users u JOIN lesson_students s ON s.student_id=u.student_id
JOIN lesson_sessions l ON l.id=s.lesson_id JOIN courses c ON c.id=l.course_id
WHERE u.id=? AND l.status='in_progress' AND l.started_at>UTC_TIMESTAMP()-INTERVAL 14 HOUR
ORDER BY l.started_at DESC,l.id DESC LIMIT 1
""",
            access.user().id());
    if (rows.isEmpty()) {
      if (change.id() != 0) throw stale();
      return Map.of();
    }
    var row = rows.get(0);
    long id = Long.parseLong(row.get("id").toString());
    if (change.id() != 0 && change.id() != id) throw stale();
    if (change.id() != 0) {
      db.one(
          "SELECT id FROM lesson_sessions WHERE id=? AND status='in_progress' FOR UPDATE",
          row.get("lesson_id"));
    }
    db.execute(
        """
        INSERT INTO lesson_live_signals(participant_id,seen_at) VALUES(?,UTC_TIMESTAMP(3))
        ON DUPLICATE KEY UPDATE seen_at=UTC_TIMESTAMP(3)
        """,
        id);
    if (change.id() != 0) update(change, false);
    row.putAll(
        db.one(
            """
SELECT raised_at,helping,done,revision,JSON_UNQUOTE(JSON_EXTRACT(s.seat_snapshot,'$.seat_label')) seat
FROM lesson_live_signals v JOIN lesson_students s ON s.id=COALESCE(v.seat_of,v.participant_id)
WHERE v.participant_id=?
""",
            id));
    return row;
  }

  void update(Change change, boolean teacher) {
    String clause =
        switch (Objects.toString(change.action(), "")) {
          case "raise" -> !teacher ? "raised_at=UTC_TIMESTAMP(3),helping=0" : null;
          case "cancel" -> !teacher ? "raised_at=NULL,helping=0" : null;
          case "done" -> !teacher ? "done=1" : null;
          case "undo" -> !teacher ? "done=0" : null;
          case "accept" -> teacher ? "helping=1" : null;
          case "resolve" -> teacher ? "raised_at=NULL,helping=0" : null;
          default -> null;
        };
    if (clause == null) throw new BusinessException("无效的互动操作");
    String guard =
        switch (change.action()) {
          case "raise" -> " AND raised_at IS NULL";
          case "accept", "resolve", "cancel" -> " AND raised_at IS NOT NULL";
          default -> "";
        };
    if (db.execute(
            "UPDATE lesson_live_signals SET "
                + clause
                + ",revision=revision+1 WHERE participant_id=? AND revision=?"
                + guard,
            change.id(),
            change.revision())
        != 1) throw stale();
  }

  private Map<String, Object> active(long lessonId, boolean lock) {
    var lesson = lessons.accessible(lessonId, lock);
    var actor = access.user();
    if (!actor.role().equals("admin")
        && !String.valueOf(actor.id()).equals(lesson.get("teacher_id")))
      throw new BusinessException(HttpStatus.FORBIDDEN, "仅授课老师可查看");
    if (!"in_progress".equals(lesson.get("status"))) throw stale();
    return lesson;
  }

  @GetMapping("/lessons/{lessonId}/live")
  @Transactional(readOnly = true)
  public Object live(@PathVariable long lessonId) {
    var lesson = active(lessonId, false);
    var people =
        db.list(
            """
SELECT s.id,v.raised_at,v.helping,v.done,v.revision,COALESCE(v.seat_of,s.id) seat_id,
  TIMESTAMPDIFF(SECOND,v.raised_at,UTC_TIMESTAMP()) wait_seconds,
  TIMESTAMPDIFF(SECOND,v.seen_at,UTC_TIMESTAMP()) age,
  a.status exam,TIMESTAMPDIFF(SECOND,a.last_answer_saved_at,UTC_TIMESTAMP()) saved_age
FROM lesson_students s JOIN lesson_sessions l ON l.id=s.lesson_id
LEFT JOIN lesson_live_signals v ON v.participant_id=s.id
LEFT JOIN account_answer_attempts a ON a.id=(
  SELECT MAX(t.attempt_id) FROM assessment_publications p
  JOIN assessment_attempt_links t ON t.publication_id=p.id AND t.student_id=s.student_id
  WHERE p.owner_id=l.teacher_id AND p.class_id=l.class_id AND p.mode='exam'
  AND p.opens_at<=UTC_TIMESTAMP() AND p.closes_at>=l.started_at)
WHERE s.lesson_id=? ORDER BY s.id
""",
            lessonId);
    var faults =
        db.list(
            "SELECT item_key,device_code FROM room_devices WHERE room_id=? AND"
                + " fault_status='fault'",
            lesson.get("actual_room_id") != null
                ? lesson.get("actual_room_id")
                : lesson.get("scheduled_room_id"));
    return Map.of("people", people, "faults", faults);
  }

  @PutMapping("/lessons/{lessonId}/live")
  @Transactional
  public void teacher(@PathVariable long lessonId, @RequestBody Change change) {
    active(lessonId, true);
    db.one("SELECT id FROM lesson_students WHERE id=? AND lesson_id=?", change.id(), lessonId);
    update(change, true);
  }

  @PutMapping("/lessons/{lessonId}/live/swap")
  @Transactional
  public void swap(@PathVariable long lessonId, @RequestBody Swap swap) {
    var lesson = active(lessonId, true);
    if (lesson.get("plan_id") == null || swap.first() == swap.second()) throw stale();
    move(lessonId, swap.first(), swap.firstSeat(), swap.secondSeat());
    move(lessonId, swap.second(), swap.secondSeat(), swap.firstSeat());
  }

  private void move(long lessonId, long id, long expected, long target) {
    db.one(
        "SELECT id FROM lesson_students WHERE lesson_id=? AND id=? AND seat_snapshot IS NOT NULL",
        lessonId,
        id);
    db.execute(
        "INSERT INTO lesson_live_signals(participant_id) VALUES(?) ON DUPLICATE KEY UPDATE"
            + " participant_id=participant_id",
        id);
    if (db.execute(
            "UPDATE lesson_live_signals SET seat_of=? WHERE participant_id=? AND"
                + " COALESCE(seat_of,participant_id)=?",
            target,
            id,
            expected)
        != 1) throw stale();
  }

  @GetMapping("/lessons/unclosed")
  public Object unclosed() {
    return db.list(
        """
SELECT l.id,l.lesson_date,c.name class_name FROM lesson_sessions l JOIN classes c ON c.id=l.class_id
WHERE l.teacher_id=? AND l.status='in_progress' AND l.started_at<UTC_TIMESTAMP()-INTERVAL 14 HOUR
ORDER BY l.started_at DESC LIMIT 20
""",
        access.user().id());
  }
}
