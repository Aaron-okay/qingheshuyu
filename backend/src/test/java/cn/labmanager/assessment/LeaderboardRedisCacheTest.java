package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class LeaderboardRedisCacheTest {
  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
  @SuppressWarnings("unchecked")
  private final ValueOperations<String, String> values = mock(ValueOperations.class);
  private final LeaderboardRedisCache cache =
      new LeaderboardRedisCache(redis, new ObjectMapper(), true, "labmanager:test");
  private final AtomicInteger builds = new AtomicInteger();
  private final HashMap<String, String> keys = new HashMap<>();

  @BeforeEach
  void connect() {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(anyString())).thenAnswer(call -> keys.get(call.<String>getArgument(0)));
    doAnswer(call -> {
      keys.put(call.getArgument(0), call.getArgument(1));
      return null;
    }).when(values).set(anyString(), anyString(), eq(Duration.ofMinutes(2)));
  }

  private AssessmentRankingStore.Snapshot rebuild(int score) {
    builds.incrementAndGet();
    return new AssessmentRankingStore.Snapshot(
        List.of(new PracticeClassRanking.Submission("27", score, null)),
        List.of(new AssessmentRankingStore.RosterEntry("27", "测试学生")));
  }

  @Test
  void sharesRankingSnapshotAndNeverReusesAnOldGradeVersion() {
    var first = cache.load(9, 0, () -> rebuild(60));
    assertEquals(first, cache.load("9", 0L, () -> fail("cache hit must not query MySQL")));
    assertEquals(100, cache.load(9, 1, () -> rebuild(100)).ranked().get(0).score());
    assertEquals(2, builds.get());
    assertEquals(2, keys.size());
  }

  @Test
  void usesMysqlAndStopsRetryingTemporarilyWhenRedisIsDown() {
    when(values.get("labmanager:test:9:0"))
        .thenThrow(new RedisConnectionFailureException("test outage"));
    assertEquals(60, cache.load(9, 0, () -> rebuild(60)).ranked().get(0).score());
    assertEquals(90, cache.load(9, 1, () -> rebuild(90)).ranked().get(0).score());
    verify(values, times(1)).get(anyString());
    verify(values, never()).set(anyString(), anyString(), any(Duration.class));
  }

  @Test
  void repairsMalformedCacheFromMysql() {
    keys.put("labmanager:test:9:0", "{truncated");
    assertEquals(70, cache.load(9, 0, () -> rebuild(70)).ranked().get(0).score());
    assertEquals(70, cache.load(9, 0, () -> fail("repaired cache hit")).ranked().get(0).score());
    assertEquals(1, builds.get());
  }
}
