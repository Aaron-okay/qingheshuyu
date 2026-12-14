package cn.labmanager.maintenance;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
final class BackupReplicaService {
  private static final String TARGET_MARKER = ".qinghe-backup-target";
  private static final String ENCRYPTED_SUFFIX = ".p7m";
  private static final Pattern ENCRYPTED_NAME =
      Pattern.compile("backup-[0-9]{8}-[0-9]{6}-[a-f0-9]{8}\\.zip\\.p7m");
  private final String replicaDirectory;
  private final String recipientCertificate;
  private final String command;
  private volatile String lastError = "";

  BackupReplicaService(
      @Value("${app.backup.replica-directory:}") String replicaDirectory,
      @Value("${app.backup.recipient-certificate:}") String recipientCertificate,
      @Value("${app.backup.encryption-command:openssl}") String command) {
    this.replicaDirectory = Objects.toString(replicaDirectory, "").strip();
    this.recipientCertificate = Objects.toString(recipientCertificate, "").strip();
    this.command = command;
  }

  Map<String, Object> status(Path primaryDirectory) {
    if (!configured()) return status("disabled", "", "");
    try {
      Path target = target(primaryDirectory);
      Instant latest = null;
      try (var files = Files.list(target)) {
        for (var file : files.toList()) {
          Path name = file.getFileName();
          if (!ENCRYPTED_NAME.matcher(name.toString()).matches()
              || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
          Instant time = Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant();
          if (latest == null || time.isAfter(latest)) latest = time;
        }
      }
      String lastSuccess = latest == null ? "" : latest.toString();
      if (!lastError.isBlank()) return status("error", lastSuccess, lastError);
      return status(latest == null ? "waiting" : "ready", lastSuccess, "");
    } catch (IOException | RuntimeException exception) {
      return status("error", "", "加密副本目录或接收证书不可用，请检查配置。");
    }
  }

  private static Map<String, Object> status(String state, String lastSuccessAt, String message) {
    return Map.of("state", state, "lastSuccessAt", lastSuccessAt, "message", message);
  }

  private boolean configured() {
    return !replicaDirectory.isBlank() || !recipientCertificate.isBlank();
  }

  private Path target(Path primaryDirectory) throws IOException {
    if (replicaDirectory.isBlank() || recipientCertificate.isBlank())
      throw new IOException("Replica paths are incomplete");
    Path target = Path.of(replicaDirectory).toRealPath();
    Path primary = primaryDirectory.toRealPath();
    Path certificate = Path.of(recipientCertificate).toRealPath();
    // A marker on the destination keeps a detached mount from becoming a local copy.
    if (target.startsWith(primary) || primary.startsWith(target) || !Files.isDirectory(target)
        || !Files.isRegularFile(target.resolve(TARGET_MARKER), LinkOption.NOFOLLOW_LINKS)
        || !Files.isRegularFile(certificate) || !Files.isReadable(certificate))
      throw new IOException("Replica destination or certificate is invalid");
    return target;
  }

  boolean replicate(Path primaryArchive) {
    if (!configured()) return false;
    Path pending = null;
    Process process = null;
    try {
      Path destination = target(primaryArchive.getParent());
      Path encrypted = destination.resolve(primaryArchive.getFileName().toString() + ENCRYPTED_SUFFIX);
      pending = Files.createTempFile(destination, ".qinghe-", ".part");
      process = new ProcessBuilder(
          command, "cms", "-encrypt", "-binary", "-aes-256-gcm", "-stream", "-outform", "DER",
          "-in", primaryArchive.toString(), "-out", pending.toString(),
          Path.of(recipientCertificate).toRealPath().toString())
          .redirectOutput(ProcessBuilder.Redirect.DISCARD)
          .redirectError(ProcessBuilder.Redirect.DISCARD)
          .start();
      if (!process.waitFor(90, TimeUnit.SECONDS) || process.exitValue() != 0 || Files.size(pending) == 0)
        throw new IOException("Could not encrypt backup");
      Files.move(pending, encrypted, StandardCopyOption.ATOMIC_MOVE);
      lastError = "";
      return true;
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      lastError = "本机备份已保留，加密副本任务中断。";
      return false;
    } catch (IOException | RuntimeException exception) {
      lastError = "本机备份已保留，加密副本未完成。请检查备份目标、证书和 OpenSSL。";
      return false;
    } finally {
      if (process != null && process.isAlive()) process.destroyForcibly();
      if (pending != null) {
        try {
          Files.deleteIfExists(pending);
        } catch (IOException ignored) {
          // A staging file is never reported as a usable backup.
        }
      }
    }
  }
}
