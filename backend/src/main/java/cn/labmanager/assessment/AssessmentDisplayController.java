package cn.labmanager.assessment;

import static cn.labmanager.common.Values.id;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.schedule.ScheduleService;
import cn.labmanager.security.AccessControl;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AssessmentDisplayController {
  private static final Duration VALIDITY = Duration.ofMinutes(90);
  private static final SecureRandom RANDOM = new SecureRandom();
  private final Map<Long, Grant> grants = new ConcurrentHashMap<>();
  private final Database database;
  private final AccessControl access;
  private final AssessmentRankingStore rankings;

  private record Grant(String digest, long actor, Instant expiresAt) {}
  record Link(String token, Instant expiresAt) {}
  record Status(Instant expiresAt) {}
  record Counts(int total, int signedOut, int ready, int working, int completed, int closed,
                int everSubmitted, int graded) {}
  record Grades(int below, int passed, int excellent, int full, int passThreshold,
                int excellentThreshold) {}
  record Entry(String key, String name, int rank, int score, boolean shared) {}
  record Recent(String name, Integer score) {}
  record Snapshot(String title, String mode, String className, int maximumScore, String phase,
                  String opensAt, String closesAt, String serverNow, boolean scoresOpen,
                  Counts counts, Grades grades, List<Entry> rows, List<Recent> recent, boolean masked, int pending, Progress progress) {}
  record Progress(String name, int gain) {}

  AssessmentDisplayController(Database database, AccessControl access, AssessmentRankingStore rankings) {
    this.database = database;
    this.access = access;
    this.rankings = rankings;
  }

  @GetMapping("/api/assessment/publications/{publicationId}/score-display")
  public ResponseEntity<Status> status(@PathVariable long publicationId) {
    requirePublicationAccess(publicationId);
    var grant = grants.get(publicationId);
    return privateResponse(new Status(grant != null && grant.expiresAt().isAfter(Instant.now())
        ? grant.expiresAt() : null));
  }

  @PostMapping("/api/assessment/publications/{publicationId}/score-display")
  public ResponseEntity<Link> open(@PathVariable long publicationId) {
    requirePublicationAccess(publicationId);
    long actor = access.user().id();
    access.audit("open_score_display", "assessment_publication", publicationId);
    var now = Instant.now();
    grants.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    var token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    var expiresAt = now.plus(VALIDITY);
    grants.put(publicationId, new Grant(ScheduleService.digest(token), actor, expiresAt));
    return privateResponse(new Link(token, expiresAt));
  }

  @DeleteMapping("/api/assessment/publications/{publicationId}/score-display")
  public ResponseEntity<Void> close(@PathVariable long publicationId) {
    requirePublicationAccess(publicationId);
    access.audit("close_score_display", "assessment_publication", publicationId);
    grants.remove(publicationId);
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @GetMapping("/api/display/scoreboard/{publicationId}")
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public ResponseEntity<Snapshot> display(
      @PathVariable long publicationId,
      @RequestHeader(value = "X-Projection-Token", required = false) String token) {
    var grant = grants.get(publicationId);
    if (grant == null || !grant.expiresAt().isAfter(Instant.now()) || token == null
        || !token.matches("[A-Za-z0-9_-]{43}") || !grant.digest().equals(ScheduleService.digest(token))) {
      throw unavailable();
    }
    var value = snapshot(publicationId, grant.actor(),false);
    if (!grant.equals(grants.get(publicationId)) || !grant.expiresAt().isAfter(Instant.now())) throw unavailable();
    return privateResponse(value);
  }

  public Snapshot snapshot(long publicationId, long actor, boolean masked) {
    var accessible = database.list(
        """
        SELECT p.title,p.mode,p.status,p.opens_at,p.maximum_score,p.grade_thresholds,
               c.name class_name, UTC_TIMESTAMP(3) server_now,
               %s effective_closes_at,%s class_ended,
               CASE WHEN %s AND %s THEN 1 ELSE 0 END scores_open,%s
        FROM assessment_publications p
        JOIN classes c ON c.id=p.class_id AND c.status='active'
        JOIN users u ON u.id=? AND u.status='active' AND u.must_change_password=0
        WHERE p.id=? AND (u.role='admin' OR (u.role='teacher' AND EXISTS (
           SELECT 1 FROM teacher_classes scope WHERE scope.user_id=u.id AND scope.class_id=c.id)))
        """.formatted(ExamRelease.CLASS_CLOSE, ExamRelease.CLASS_ENDED,
            ExamRelease.SCORE_OPEN, PracticeFeedback.SCORE_ALLOWED_SQL, AssessmentRankingStore.VERSION),
        actor, publicationId);
    if (accessible.isEmpty()) throw unavailable();
    var task = accessible.get(0);
    var counts = loadCounts(publicationId);
    var maximum = number(task, "maximum_score");
    var thresholds = GradeThresholds.fromStorage(database, task.get("grade_thresholds"));
    boolean scoresOpen = ExamRelease.truth(task.get("scores_open"));
    var rows = scoresOpen ? loadEntries(publicationId, task.get("ranking_version"),masked) : List.<Entry>of();
    var grades = summarize(rows, maximum, thresholds);
    var recent = scoresOpen ? loadRecent(publicationId,masked) : List.<Recent>of();
    var now = string(task, "server_now");
    var opens = string(task, "opens_at");
    var phase = "closed".equals(task.get("status")) || ExamRelease.truth(task.get("class_ended"))
        ? "closed" : Instant.parse(now).isBefore(Instant.parse(opens)) ? "waiting" : "running";
    int pending = scoresOpen ? (int)database.count("""
        SELECT COUNT(*) FROM assessment_attempt_links l JOIN account_answer_attempts a ON a.id=l.attempt_id
        WHERE l.publication_id=? AND a.status='submitted' AND a.total_score IS NULL
        """,publicationId) : 0;
    Progress progress = null;
    if (scoresOpen && phase.equals("closed") && "practice".equals(task.get("mode"))) {
      var gains = database.list("""
          SELECT r.name_snapshot, v.best - first_try.total_score gain
          FROM (SELECT l.student_id,MIN(l.attempt_id) initial_id,MAX(a.total_score) best
                FROM assessment_attempt_links l JOIN account_answer_attempts a ON a.id=l.attempt_id
                WHERE l.publication_id=? AND a.status='submitted' AND a.total_score IS NOT NULL
                GROUP BY l.student_id) v
          JOIN account_answer_attempts first_try ON first_try.id=v.initial_id
          JOIN assessment_publication_students r ON r.publication_id=? AND r.student_id=v.student_id
          WHERE v.best>first_try.total_score ORDER BY gain DESC,v.student_id LIMIT 1
          """,publicationId,publicationId);
      if (!gains.isEmpty()) progress = new Progress(masked ? "同学" : string(gains.get(0),"name_snapshot"), number(gains.get(0),"gain"));
    }
    return new Snapshot(
        string(task, "title"), string(task, "mode"), string(task, "class_name"), maximum,
        phase, opens, string(task, "effective_closes_at"), now, scoresOpen, counts, grades, rows, recent, masked, pending, progress);
  }

  public void requirePublicationAccess(long publicationId) {
    var task = database.one("SELECT class_id FROM assessment_publications WHERE id=?", publicationId);
    access.classAccess(id(task.get("class_id")));
  }

  private Counts loadCounts(long publicationId) {
    var row = database.one(
        """
        SELECT COUNT(*) total,
               COUNT(CASE WHEN a.id IS NULL AND account.id IS NULL THEN 1 END) signed_out,
               COUNT(CASE WHEN a.id IS NULL AND account.id IS NOT NULL THEN 1 END) ready,
               COUNT(CASE WHEN a.status='in_progress' THEN 1 END) working,
               COUNT(CASE WHEN a.status='submitted' THEN 1 END) completed,
               COUNT(CASE WHEN a.status='closed' THEN 1 END) closed
        FROM assessment_publication_students roster
        LEFT JOIN account_answer_attempts a ON a.id=(
           SELECT MAX(link.attempt_id) FROM assessment_attempt_links link
           WHERE link.publication_id=roster.publication_id AND link.student_id=roster.student_id)
        LEFT JOIN users account ON account.student_id=roster.student_id AND account.role='student'
           AND account.status='active' AND EXISTS (
              SELECT 1 FROM SPRING_SESSION s WHERE s.PRINCIPAL_NAME=account.username
              AND s.EXPIRY_TIME>UNIX_TIMESTAMP(UTC_TIMESTAMP(3))*1000)
        WHERE roster.publication_id=?
        """, publicationId);
    var submitted = database.one(
        """
        SELECT COUNT(DISTINCT link.student_id) submitted,
               COUNT(DISTINCT CASE WHEN a.total_score IS NOT NULL THEN link.student_id END) graded
        FROM assessment_attempt_links link
        JOIN account_answer_attempts a ON a.id=link.attempt_id
        WHERE link.publication_id=? AND a.status='submitted'
        """, publicationId);
    return new Counts(number(row, "total"), number(row, "signed_out"), number(row, "ready"),
        number(row, "working"), number(row, "completed"), number(row, "closed"),
        number(submitted, "submitted"), number(submitted, "graded"));
  }

  private List<Entry> loadEntries(long publicationId, Object version, boolean masked) {
    var saved = rankings.read(publicationId, version);
    var roster = new HashMap<String, AssessmentRankingStore.RosterEntry>();
    var keys = new HashMap<String, String>();
    for (int index = 0; index < saved.roster().size(); index++) {
      var student = saved.roster().get(index);
      roster.put(student.id(), student);
      keys.put(student.id(), "r" + (index + 1));
    }
    var rows = new ArrayList<Entry>();
    for (var placement : PracticeClassRanking.placements(saved.ranked())) {
      var best = placement.best();
      var student = roster.get(best.studentId());
      if (student != null) {
        rows.add(new Entry(keys.get(student.id()), masked ? "同学 " + keys.get(student.id()).substring(1) : student.name(), placement.position(),
            best.score(), placement.shared()));
      }
    }
    return rows;
  }

  static Grades summarize(List<Entry> rows, int maximum, GradeThresholds thresholds) {
    int below = 0, passed = 0, excellent = 0, full = 0;
    for (var row : rows) {
      long scaled = 100L * row.score();
      if (maximum > 0 && row.score() == maximum) full++;
      else if (scaled >= (long) maximum * thresholds.excellent()) excellent++;
      else if (scaled >= (long) maximum * thresholds.pass()) passed++;
      else below++;
    }
    return new Grades(below, passed, excellent, full, thresholds.pass(), thresholds.excellent());
  }

  private List<Recent> loadRecent(long publicationId,boolean masked) {
    return database.list(
        """
        SELECT roster.name_snapshot, a.total_score
        FROM assessment_attempt_links link
        JOIN assessment_publication_students roster
          ON roster.publication_id=link.publication_id AND roster.student_id=link.student_id
        JOIN account_answer_attempts a ON a.id=link.attempt_id
        WHERE link.publication_id=? AND a.status='submitted'
        ORDER BY a.submitted_at DESC,a.id DESC LIMIT 2
        """, publicationId).stream().map(row -> new Recent(masked ? "同学" : string(row, "name_snapshot"),
         row.get("total_score") == null ? null : number(row, "total_score"))).toList();
  }

  private static <T> ResponseEntity<T> privateResponse(T data) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .header("Referrer-Policy", "no-referrer").body(data);
  }

  private static BusinessException unavailable() {
    return new BusinessException(HttpStatus.NOT_FOUND, "成绩大屏链接已失效");
  }

  private static int number(Map<String, Object> row, String key) {
    return ((Number) row.get(key)).intValue();
  }

  private static String string(Map<String, Object> row, String key) {
    return Objects.toString(row.get(key));
  }
}
