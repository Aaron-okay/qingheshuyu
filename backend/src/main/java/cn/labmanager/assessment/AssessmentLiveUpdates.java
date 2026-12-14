package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class AssessmentLiveUpdates {
  enum Audience { MONITOR, RANKING }

  private record Channel(long publicationId, Audience audience) {}
  private record Subscription(long id, long userId, String sessionId, Channel channel, SseEmitter stream) {}

  private static final int MAX_STREAMS = 160;
  private static final int STREAMS_PER_ACCOUNT = 4;
  private static final long HEARTBEAT_NS = Duration.ofSeconds(15).toNanos();
  private final Database database;
  private final AtomicLong sequence = new AtomicLong();
  private final Map<Long, Subscription> subscribers = new ConcurrentHashMap<>();
  private final Set<Channel> changes = ConcurrentHashMap.newKeySet();
  private final Map<Long, Long> presenceChanges = new ConcurrentHashMap<>();
  private long heartbeatAt;

  public AssessmentLiveUpdates(Database database) {
    this.database = database;
  }

  SseEmitter subscribe(long publicationId, Audience audience, long userId, String sessionId) {
    var channel = new Channel(publicationId, audience);
    // Reuse the normal application session. Connection IDs are not credentials or cursors.
    var subscription = new Subscription(
        sequence.incrementAndGet(), userId, sessionId, channel, new SseEmitter(180_000L));
    if (!authorizedSessions(channel, List.of(subscription)).contains(sessionId)) {
      throw new BusinessException(HttpStatus.FORBIDDEN, "当前账号无法订阅这场测评");
    }
    synchronized (subscribers) {
      long connections = subscribers.values().stream().filter(item -> item.userId() == userId).count();
      if (subscribers.size() >= MAX_STREAMS || connections >= STREAMS_PER_ACCOUNT) {
        throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "实时连接暂满，将使用定时刷新");
      }
      var emitter = subscription.stream();
      emitter.onCompletion(() -> remove(subscription));
      emitter.onError(error -> remove(subscription));
      emitter.onTimeout(() -> close(subscription));
      // The initial GET after ready also covers changes during connection setup and reconnects.
      send(subscription, "ready");
      subscribers.put(subscription.id(), subscription);
      return emitter;
    }
  }

  void changed(long publicationId, boolean monitor, boolean ranking) {
    afterCommit(() -> {
      if (monitor) enqueue(new Channel(publicationId, Audience.MONITOR));
      if (ranking) enqueue(new Channel(publicationId, Audience.RANKING));
    });
  }

  void changedByAttempt(long attemptId, boolean monitor, boolean ranking) {
    // No realtime observers: avoid adding a lookup to every submit.
    if (subscribers.isEmpty()) return;
    for (var link : database.list(
        "SELECT publication_id FROM assessment_attempt_links WHERE attempt_id=?", attemptId)) {
      changed(Long.parseLong(link.get("publication_id").toString()), monitor, ranking);
    }
  }

  public void studentPresenceChanged(long accountId) {
    if (subscribers.isEmpty()) return;
    // Spring Session saves a newly authenticated session as the login response commits.
    presenceChanges.put(accountId, System.nanoTime() + Duration.ofMillis(800).toNanos());
  }

  private void enqueue(Channel channel) {
    if (subscribers.values().stream().anyMatch(item -> item.channel().equals(channel))) {
      changes.add(channel);
    }
  }

  private static void afterCommit(Runnable work) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override public void afterCommit() { work.run(); }
      });
    } else {
      work.run();
    }
  }

  @Scheduled(fixedDelay = 450, scheduler = "assessmentLiveScheduler")
  void dispatch() {
    if (subscribers.isEmpty()) {
      changes.clear();
      presenceChanges.clear();
      return;
    }
    long now = System.nanoTime();
    boolean heartbeat = heartbeatAt == 0 || now - heartbeatAt >= HEARTBEAT_NS;
    if (heartbeat) heartbeatAt = now;

    Set<Channel> pending = new HashSet<>();
    for (Channel channel : changes) if (changes.remove(channel)) pending.add(channel);
    Set<Long> accounts = new HashSet<>();
    presenceChanges.forEach((accountId, due) -> {
      if (now - due >= 0 && presenceChanges.remove(accountId, due)) accounts.add(accountId);
    });
    if (!heartbeat && pending.isEmpty() && accounts.isEmpty()) return;

    var groups = subscribers.values().stream().collect(Collectors.groupingBy(Subscription::channel));
    if (!accounts.isEmpty()) {
      for (var channel : groups.keySet()) {
        if (channel.audience() != Audience.MONITOR) continue;
        var parameters = new ArrayList<Object>();
        parameters.add(channel.publicationId());
        parameters.addAll(accounts);
        if (database.count(
            "SELECT COUNT(*) FROM assessment_publication_students r JOIN users u"
                + " ON u.student_id=r.student_id WHERE r.publication_id=? AND u.id IN ("
                + placeholders(accounts.size()) + ")", parameters.toArray()) > 0) {
          pending.add(channel);
        }
      }
    }

    groups.forEach((channel, targets) -> {
      boolean changed = pending.contains(channel);
      if (!changed && !heartbeat) return;
      Set<String> allowed = authorizedSessions(channel, targets);
      for (var subscriber : targets) {
        if (!subscribers.containsKey(subscriber.id())) continue;
        if (!allowed.contains(subscriber.sessionId())) {
          send(subscriber, "access-changed");
          close(subscriber);
        } else if (changed) {
          send(subscriber, channel.audience() == Audience.MONITOR ? "monitor-changed" : "ranking-changed");
        } else {
          send(subscriber, "heartbeat");
        }
      }
    });
  }

  private Set<String> authorizedSessions(Channel channel, List<Subscription> targets) {
    // Check current session, role and class scope in one query per publication and audience.
    // An async Servlet request must not keep a stale SecurityContext authorized indefinitely.
    List<String> sessionIds = targets.stream().map(Subscription::sessionId).distinct().toList();
    var parameters = new ArrayList<Object>();
    parameters.add(channel.publicationId());
    parameters.addAll(sessionIds);
    String query = """
        SELECT session.SESSION_ID AS session_id
        FROM assessment_publications p JOIN classes c ON c.id=p.class_id AND c.status='active'
        JOIN SPRING_SESSION session ON session.EXPIRY_TIME > UNIX_TIMESTAMP(UTC_TIMESTAMP(3))*1000
        JOIN users u ON u.username=session.PRINCIPAL_NAME AND u.status='active'
        WHERE p.id=? AND COALESCE(u.must_change_password,0)=0 AND session.SESSION_ID IN (%s)
        """.formatted(placeholders(sessionIds.size()));
    if (channel.audience() == Audience.MONITOR) {
      query += " AND (u.role='admin' OR (u.role='teacher' AND EXISTS"
          + " (SELECT 1 FROM teacher_classes tc WHERE tc.class_id=p.class_id AND tc.user_id=u.id)))";
    } else {
      query += " AND u.role='student' AND EXISTS (SELECT 1 FROM students s"
          + " WHERE s.id=u.student_id AND s.status='active')"
          + " AND EXISTS (SELECT 1 FROM assessment_publication_students roster"
          + " WHERE roster.publication_id=p.id AND roster.student_id=u.student_id)"
          + " AND " + AssessmentLeaderboardService.RELEASED
          + " AND " + AssessmentLeaderboardService.MEMBERSHIP
          + " AND " + AssessmentLeaderboardService.SUBMITTED;
    }
    return database.list(query, parameters.toArray()).stream()
        .map(row -> row.get("session_id").toString()).collect(Collectors.toSet());
  }

  private static String placeholders(int count) {
    return String.join(",", java.util.Collections.nCopies(count, "?"));
  }

  private void send(Subscription subscriber, String event) {
    try {
      subscriber.stream().send(SseEmitter.event().name(event).data("{}").reconnectTime(4_000));
    } catch (IOException | IllegalStateException disconnected) {
      remove(subscriber);
    }
  }

  private void close(Subscription subscriber) {
    remove(subscriber);
    subscriber.stream().complete();
  }

  private void remove(Subscription subscriber) {
    subscribers.remove(subscriber.id(), subscriber);
  }
}

@Configuration(proxyBeanMethods = false)
class AssessmentLiveScheduling {
  @Bean(defaultCandidate = false)
  ThreadPoolTaskScheduler assessmentLiveScheduler() {
    var scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(1);
    scheduler.setThreadNamePrefix("assessment-live-");
    return scheduler;
  }
}
