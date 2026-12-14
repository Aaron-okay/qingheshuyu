package cn.labmanager.assessment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class LeaderboardRedisCache {
  private static final Logger LOG = LoggerFactory.getLogger(LeaderboardRedisCache.class);
  private static final Duration TTL = Duration.ofMinutes(2);
  private static final long REDIS_RETRY_MS = 5000;
  private final StringRedisTemplate redis;
  private final ObjectMapper mapper;
  private final boolean enabled;
  private final String namespace;
  private final Object[] missLocks = new Object[64];
  private volatile long retryAfterMillis;
  private volatile Status observation;

  public record Status(String state, String checkedAt) {}

  LeaderboardRedisCache(
      StringRedisTemplate redis,
      ObjectMapper mapper,
      @Value("${app.leaderboard.redis-enabled}") boolean enabled,
      @Value("${app.leaderboard.redis-namespace}") String namespace) {
    this.redis = redis;
    this.mapper = mapper;
    this.enabled = enabled;
    this.observation = new Status(enabled ? "unknown" : "disabled", null);
    this.namespace = namespace;
    for (int index = 0; index < missLocks.length; index++) missLocks[index] = new Object();
  }

  AssessmentRankingStore.Snapshot load(
      Object publicationId, Object version, Supplier<AssessmentRankingStore.Snapshot> rebuild) {
    if (!available()) return rebuild.get();
    String key = namespace + ":" + publicationId + ":" + version;
    var cached = lookup(key);
    if (cached != null) return cached;
    if (!available()) return rebuild.get();

    var lock = missLocks[Math.floorMod(publicationId.toString().hashCode(), missLocks.length)];
    synchronized (lock) {
      if (!available()) return rebuild.get();
      cached = lookup(key);
      if (cached != null) return cached;
      var snapshot = rebuild.get();
      if (available()) store(key, snapshot);
      return snapshot;
    }
  }

  @EventListener(ApplicationReadyEvent.class)
  @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
  public void verifyConnection() {
    if (!enabled) return;
    String challenge = UUID.randomUUID().toString();
    String key = namespace + ":probe:" + challenge;
    try {
      var values = redis.opsForValue();
      values.set(key, challenge, Duration.ofSeconds(30));
      if (challenge.equals(values.get(key))) {
        if (!"healthy".equals(observation.state())) LOG.info("Leaderboard Redis read/write ready");
        retryAfterMillis = 0;
        observe("healthy");
      } else temporarilyUnavailable("probe-mismatch");
    } catch (DataAccessException failure) {
      temporarilyUnavailable(failure.getClass().getSimpleName());
    }
  }

  public Status status() { return observation; }

  private void observe(String state) {
    observation = new Status(state, Instant.now().toString());
  }

  private boolean available() {
    return enabled && System.currentTimeMillis() >= retryAfterMillis;
  }

  private AssessmentRankingStore.Snapshot lookup(String key) {
    try {
      String json = redis.opsForValue().get(key);
      if (json != null) return mapper.readValue(json, AssessmentRankingStore.Snapshot.class);
    } catch (DataAccessException failure) {
      temporarilyUnavailable(failure.getClass().getSimpleName());
    } catch (JsonProcessingException invalid) {
      LOG.warn("Skipping an unreadable leaderboard snapshot");
    }
    return null;
  }

  private void store(String key, AssessmentRankingStore.Snapshot snapshot) {
    try {
      redis.opsForValue().set(key, mapper.writeValueAsString(snapshot), TTL);
      observe("healthy");
    } catch (DataAccessException failure) {
      temporarilyUnavailable(failure.getClass().getSimpleName());
    } catch (JsonProcessingException invalid) {
      LOG.warn("Could not serialize a leaderboard snapshot");
    }
  }

  private void temporarilyUnavailable(String failure) {
    observe("fallback");
    if (System.currentTimeMillis() < retryAfterMillis) return;
    retryAfterMillis = System.currentTimeMillis() + REDIS_RETRY_MS;
    LOG.warn("Leaderboard Redis unavailable, using MySQL ({})", failure);
  }
}
