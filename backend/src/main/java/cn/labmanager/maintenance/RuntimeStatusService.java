package cn.labmanager.maintenance;

import cn.labmanager.assessment.LeaderboardRedisCache;
import cn.labmanager.security.AccessControl;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class RuntimeStatusService {
  private final AccessControl access;
  private final BackupService backups;
  private final AnswerOperationMonitor answers;
  private final LeaderboardRedisCache redis;
  private final String backupDirectory;
  private final String mediaDirectory;

  RuntimeStatusService(AccessControl access, BackupService backups, AnswerOperationMonitor answers,
      LeaderboardRedisCache redis,
      @Value("${app.backup.directory:.runtime/backups}") String backupDirectory,
      @Value("${app.assessment.media-directory:.runtime/assessment-media}") String mediaDirectory) {
    this.access = access;
    this.backups = backups;
    this.answers = answers;
    this.redis = redis;
    this.backupDirectory = backupDirectory;
    this.mediaDirectory = mediaDirectory;
  }

  public record BackupStatus(boolean reachable, boolean enabled, String lastSuccessAt,
      String issue, String replicaState, String replicaLastSuccessAt) {}

  public record Storage(String kind, Long totalBytes, Long usableBytes) {}

  public Map<String, Object> status() {
    access.administrator();
    return Map.of("asOf", Instant.now().toString(), "answers", answers.summary(), "redis", redis.status(),
        "backup", backupStatus(), "storage", List.of(storage("backup", backupDirectory), storage("media", mediaDirectory)));
  }

  private BackupStatus backupStatus() {
    try {
      var state = backups.list();
      String lastSuccess = "";
      if (state.get("backups") instanceof List<?> archives && !archives.isEmpty()
          && archives.get(0) instanceof Map<?, ?> newest)
        lastSuccess = String.valueOf(newest.get("createdAt"));
      var replica = state.get("replica") instanceof Map<?, ?> value ? value : Map.of();
      return new BackupStatus(true, Boolean.TRUE.equals(state.get("enabled")), lastSuccess,
          String.valueOf(state.get("lastError")),
          replica.get("state") instanceof String value ? value : "unknown",
          replica.get("lastSuccessAt") instanceof String value ? value : "");
    } catch (Exception exception) {
      return new BackupStatus(false, false, "", "无法读取本机备份状态，请检查备份目录。", "unknown", "");
    }
  }

  private static Storage storage(String kind, String location) {
    try {
      Path path = Path.of(location).toAbsolutePath().normalize();
      while (path != null && !Files.exists(path)) path = path.getParent();
      if (path != null) {
        var disk = Files.getFileStore(path);
        return new Storage(kind, disk.getTotalSpace(), disk.getUsableSpace());
      }
    } catch (IOException | RuntimeException ignored) {
      // Show "unavailable" instead of exposing a host filesystem path.
    }
    return new Storage(kind, null, null);
  }
}
