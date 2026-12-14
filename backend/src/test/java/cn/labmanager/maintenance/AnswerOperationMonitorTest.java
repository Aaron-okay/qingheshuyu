package cn.labmanager.maintenance;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AnswerOperationMonitorTest {
  @Test
  void trendsUseTheSameWindowAsTotalsWithoutFillingPreStartupMinutes() {
    var clock = new MutableClock();
    var monitor = new AnswerOperationMonitor(clock);
    monitor.record(AnswerOperationMonitor.Operation.SAVE, 200, 100_000_000);
    clock.advance(Duration.ofMinutes(14));
    monitor.record(AnswerOperationMonitor.Operation.SUBMIT, 200, 100_000_000);
    var timeline = (Map<?, ?>) monitor.summary().get("timeline");
    var recent = (List<?>) timeline.get("recent");
    var daily = (List<?>) timeline.get("daily");
    assertEquals(15, recent.size());
    assertEquals(24, daily.size());
    assertEquals(new AnswerOperationMonitor.TrafficPoint("2026-12-02T00:00:00Z", 1L, 0L), recent.get(0));
    assertEquals(new AnswerOperationMonitor.TrafficPoint("2026-12-02T00:14:00Z", 0L, 1L), recent.get(14));
    assertEquals(null, ((AnswerOperationMonitor.TrafficPoint) daily.get(22)).save());
    assertEquals(1L, ((AnswerOperationMonitor.TrafficPoint) daily.get(23)).save());
    assertEquals(1L, ((AnswerOperationMonitor.TrafficPoint) daily.get(23)).submit());
  }

  @Test
  void separatesSavesFromSubmissionsAndAgesOldBuckets() {
    var clock = new MutableClock();
    var monitor = new AnswerOperationMonitor(clock);
    monitor.record(AnswerOperationMonitor.Operation.SAVE, 200, 200_000_000);
    monitor.record(AnswerOperationMonitor.Operation.SAVE, 409, 80_000_000);
    monitor.record(AnswerOperationMonitor.Operation.SAVE, 403, 200_000_000);
    monitor.record(AnswerOperationMonitor.Operation.SUBMIT, 503, 1_500_000_000);

    assertEquals(new AnswerOperationMonitor.Totals(3, 0, 1, 1, 0), totals(monitor, "recent", "save"));
    assertEquals(new AnswerOperationMonitor.Totals(1, 1, 0, 0, 1), totals(monitor, "recent", "submit"));
    clock.advance(Duration.ofMinutes(15));
    assertEquals(0, totals(monitor, "recent", "save").total());
    assertEquals(3, totals(monitor, "daily", "save").total());
    clock.advance(Duration.ofMinutes(24 * 60 - 15));
    assertEquals(0, totals(monitor, "daily", "save").total());
    monitor.record(AnswerOperationMonitor.Operation.SUBMIT, 200, 100_000_000);
    assertEquals(new AnswerOperationMonitor.Totals(1, 0, 0, 0, 0), totals(monitor, "daily", "submit"));
  }

  private static AnswerOperationMonitor.Totals totals(AnswerOperationMonitor monitor, String window,
      String operation) {
    return (AnswerOperationMonitor.Totals) ((Map<?, ?>) monitor.summary().get(window)).get(operation);
  }

  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-12-02T00:00:00Z");

    void advance(Duration elapsed) {
      now = now.plus(elapsed);
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.fixed(now, zone);
    }
  }
}
