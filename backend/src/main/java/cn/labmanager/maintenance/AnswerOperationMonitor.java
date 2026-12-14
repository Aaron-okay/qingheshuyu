package cn.labmanager.maintenance;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public final class AnswerOperationMonitor extends OncePerRequestFilter {
  private static final String REQUEST_ATTRIBUTE = AnswerOperationMonitor.class.getName();
  private static final int MAX_MINUTES = 24 * 60;
  private static final long MINUTE_MILLIS = 60_000;
  private static final long SLOW_NANOS = 1_500_000_000;
  private final Clock clock;
  private final Instant startedAt;
  private final Bucket[] buckets = new Bucket[MAX_MINUTES];

  public enum Operation { SAVE, SUBMIT }

  public AnswerOperationMonitor() {
    this(Clock.systemUTC());
  }

  AnswerOperationMonitor(Clock clock) {
    this.clock = clock;
    this.startedAt = clock.instant();
  }

  public static void mark(HttpServletRequest request, Operation operation) {
    request.setAttribute(REQUEST_ATTRIBUTE, operation);
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !request.getRequestURI().startsWith("/api/student-assessment/attempts/");
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain chain) throws ServletException, IOException {
    long start = System.nanoTime();
    boolean completed = false;
    try {
      chain.doFilter(request, response);
      completed = true;
    } finally {
      if (request.getAttribute(REQUEST_ATTRIBUTE) instanceof Operation operation)
        record(operation, completed ? response.getStatus() : 500, System.nanoTime() - start);
    }
  }

  synchronized void record(Operation operation, int status, long durationNanos) {
    long minute = Math.floorDiv(clock.millis(), MINUTE_MILLIS);
    int index = Math.floorMod(minute, MAX_MINUTES);
    Bucket bucket = buckets[index];
    if (bucket == null || bucket.minute != minute) buckets[index] = bucket = new Bucket(minute);
    Counters counts = operation == Operation.SAVE ? bucket.save : bucket.submit;
    counts.total++;
    if (status >= 500) counts.errors++;
    else if (status == 409) counts.conflicts++;
    else if (status >= 400) counts.rejected++;
    if (durationNanos >= SLOW_NANOS) counts.slow++;
  }

  public synchronized Map<String, Object> summary() {
    long now = Math.floorDiv(clock.millis(), MINUTE_MILLIS);
    return Map.of("startedAt", startedAt.toString(), "recent", summarize(now, 15),
        "daily", summarize(now, MAX_MINUTES), "slowThresholdMs", SLOW_NANOS / 1_000_000,
        "timeline", Map.of("recent", timeline(now, 15, 1), "daily", timeline(now, 24, 60)));
  }

  private Map<String, Totals> summarize(long now, int minutes) {
    Counters save = new Counters(), submit = new Counters();
    for (int offset = 0; offset < minutes; offset++) {
      Bucket bucket = bucketAt(now - offset);
      if (bucket != null) {
        save.add(bucket.save);
        submit.add(bucket.submit);
      }
    }
    return Map.of("save", save.totals(), "submit", submit.totals());
  }

  private Bucket bucketAt(long minute) {
    Bucket bucket = buckets[Math.floorMod(minute, MAX_MINUTES)];
    return bucket != null && bucket.minute == minute ? bucket : null;
  }

  private List<TrafficPoint> timeline(long now, int count, int span) {
    var points = new ArrayList<TrafficPoint>(count);
    long firstTrackedMinute = Math.floorDiv(startedAt.toEpochMilli(), MINUTE_MILLIS);
    long windowStart = now + 1 - (long) count * span;
    for (int index = 0; index < count; index++) {
      long start = windowStart + (long) index * span;
      long save = 0, submit = 0;
      for (long minute = start; minute < start + span; minute++) {
        var bucket = bucketAt(minute);
        if (bucket != null) {
          save += bucket.save.total;
          submit += bucket.submit.total;
        }
      }
      boolean tracked = start + span > firstTrackedMinute;
      points.add(new TrafficPoint(Instant.ofEpochMilli(start * MINUTE_MILLIS).toString(),
          tracked ? save : null, tracked ? submit : null));
    }
    return points;
  }

  public record TrafficPoint(String startAt, Long save, Long submit) {}
  public record Totals(long total, long errors, long conflicts, long rejected, long slow) {}

  private static final class Counters {
    long total, errors, conflicts, rejected, slow;
    void add(Counters other) {
      total += other.total;
      errors += other.errors;
      conflicts += other.conflicts;
      rejected += other.rejected;
      slow += other.slow;
    }
    Totals totals() { return new Totals(total, errors, conflicts, rejected, slow); }
  }

  private static final class Bucket {
    final long minute;
    final Counters save = new Counters(), submit = new Counters();
    Bucket(long minute) { this.minute = minute; }
  }
}
