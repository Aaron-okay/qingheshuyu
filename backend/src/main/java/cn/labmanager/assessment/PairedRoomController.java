package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.schedule.ScheduleService;
import cn.labmanager.security.AccessControl;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.*;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
class PairedRoomController {
  private final ScoreRoomController codes;
  private final Database db;
  private final AccessControl access;
  private final AssessmentDisplayController boards;
  private final SecureRandom random = new SecureRandom();
  private final Map<String, Ticket> pending = new HashMap<>();
  private final Map<Long, List<Instant>> attempts = new HashMap<>();
  // Only the binding survives a restart. Displaying marks always requires a live, timed grant.
  private final Map<String, Show> shows = new ConcurrentHashMap<>();

  PairedRoomController(
      Database db,
      AccessControl access,
      AssessmentDisplayController boards,
      ScoreRoomController codes) {
    this.codes = codes;
    this.db = db;
    this.access = access;
    this.boards = boards;
  }

  record Ticket(String digest, Instant until) {}

  record Code(String code, String token, Instant until) {}

  record Bind(String code, String name) {}

  record Command(String action, boolean masked) {}

  record Show(
      long publication,
      long owner,
      boolean paused,
      boolean masked,
      Instant until,
      String generation) {}

  record Room(String id, String name, Show show) {}

  record Screen(String state, String generation, AssessmentDisplayController.Snapshot data) {}

  private static <T> ResponseEntity<T> reply(T value) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
  }

  @PostMapping("/api/display/room/code")
  public synchronized ResponseEntity<Code> code() {
    var now = Instant.now();
    pending.values().removeIf(t -> !t.until().isAfter(now));
    if (pending.size() >= 256) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "请稍后再试");
    db.execute(
        "DELETE FROM score_projection_codes WHERE slot IS NULL AND expires_ms<=?",
        now.toEpochMilli());
    String generation = UUID.randomUUID().toString();
    var digits = new java.util.concurrent.atomic.AtomicReference<String>();
    ScoreRoomController.allocate(
        () -> 100000 + random.nextInt(900000),
        candidate -> {
          if (pending.containsKey(candidate) || !codes.reserve(candidate, generation))
            throw new org.springframework.dao.DuplicateKeyException("Reserved");
          // A null slot reserves digits, never a grant to view a publication.
          db.execute(
              "INSERT INTO"
                  + " score_projection_codes(code,generation,owner_id,publication_id,expires_ms)"
                  + " VALUES(?,?,0,0,?)",
              candidate,
              generation,
              now.plusSeconds(180).toEpochMilli());
          digits.set(candidate);
        });
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    var until = now.plusSeconds(180);
    pending.put(digits.get(), new Ticket(ScheduleService.digest(token), until));
    return reply(new Code(digits.get(), token, until));
  }

  @PostMapping("/api/assessment/score-rooms")
  public synchronized ResponseEntity<Void> bind(@RequestBody Bind input) {
    long owner = access.user().id();
    var now = Instant.now();
    var tries = attempts.computeIfAbsent(owner, key -> new ArrayList<>());
    tries.removeIf(t -> t.isBefore(now.minusSeconds(60)));
    if (tries.size() >= 6) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "请一分钟后再配对");
    tries.add(now);
    if (input.name() == null || input.name().isBlank() || input.name().length() > 24)
      throw new BusinessException("请填写机房名称，最多24个字");
    var ticket = pending.remove(input.code());
    if (ticket == null || !ticket.until().isAfter(now)) throw new BusinessException("配对码无效或已过期");
    db.execute(
        "INSERT INTO score_wall_rooms(owner_id,label,token_hash) VALUES(?,?,?)",
        owner,
        input.name().strip(),
        ticket.digest());
    access.audit("bind_score_room", "user", owner);
    return reply(null);
  }

  @GetMapping("/api/assessment/score-rooms")
  public ResponseEntity<List<Room>> list() {
    long owner = access.user().id();
    return reply(
        db
            .list(
                "SELECT id,label,token_hash FROM score_wall_rooms WHERE owner_id=? ORDER BY id",
                owner)
            .stream()
            .map(
                r ->
                    new Room(
                        r.get("id").toString(),
                        r.get("label").toString(),
                        current(r.get("token_hash").toString())))
            .toList());
  }

  private Show current(String hash) {
    return shows.computeIfPresent(hash, (k, v) -> v.until().isAfter(Instant.now()) ? v : null);
  }

  @PostMapping("/api/assessment/publications/{publication}/score-rooms/{id}")
  public synchronized ResponseEntity<Void> control(
      @PathVariable long publication, @PathVariable long id, @RequestBody Command input) {
    boards.requirePublicationAccess(publication);
    long owner = access.user().id();
    String hash =
        db.one("SELECT token_hash FROM score_wall_rooms WHERE owner_id=? AND id=?", owner, id)
            .get("token_hash")
            .toString();
    var show = current(hash);
    String action = Objects.toString(input.action(), "");
    if (!Set.of("start", "stop", "unbind").contains(action)
        && (show == null || show.publication() != publication))
      throw new BusinessException("当前任务已变更，请刷新");
    switch (action) {
      case "start" ->
          shows.put(
              hash,
              new Show(
                  publication,
                  owner,
                  false,
                  input.masked(),
                  Instant.now().plusSeconds(5400),
                  UUID.randomUUID().toString()));
      case "stop" -> shows.remove(hash);
      case "unbind" -> {
        db.execute("DELETE FROM score_wall_rooms WHERE id=? AND owner_id=?", id, owner);
        shows.remove(hash);
      }
      case "pause", "resume", "privacy", "extend" ->
          shows.put(
              hash,
              new Show(
                  publication,
                  owner,
                  action.equals("pause") || (!action.equals("resume") && show.paused()),
                  action.equals("privacy") ? input.masked() : show.masked(),
                  action.equals("extend") ? show.until().plusSeconds(1800) : show.until(),
                  show.generation()));
      default -> throw new BusinessException("无效操作");
    }
    access.audit("screen_" + action, "score_room", id);
    return reply(null);
  }

  @GetMapping("/api/display/room")
  @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
  public ResponseEntity<?> read(
      @RequestHeader(value = "X-Projection-Token", required = false) String token) {
    if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw missing();
    String hash = ScheduleService.digest(token);
    synchronized (this) {
      if (pending.values().stream()
          .anyMatch(t -> t.digest().equals(hash) && t.until().isAfter(Instant.now())))
        return reply(new Screen("pair", "", null));
    }
    if (db.count("SELECT COUNT(*) FROM score_wall_rooms WHERE token_hash=?", hash) == 0) {
      return codes.read(token);
    }
    var show = current(hash);
    if (show == null) return reply(new Screen("idle", "", null));
    if (show.paused()) return reply(new Screen("paused", show.generation(), null));
    try {
      var data = boards.snapshot(show.publication(), show.owner(), show.masked());
      if (show.equals(current(hash))) return reply(new Screen("active", show.generation(), data));
    } catch (BusinessException e) {
      if (e.getStatus() != HttpStatus.NOT_FOUND) throw e;
      shows.remove(hash, show);
    }
    return reply(new Screen("idle", "", null));
  }

  private BusinessException missing() {
    return new BusinessException(HttpStatus.NOT_FOUND, "设备未绑定");
  }
}
