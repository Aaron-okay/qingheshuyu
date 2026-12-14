package cn.labmanager.maintenance;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class BackupService {
  private final Database database;
  private final AccessControl access;
  private final BackupReplicaService replicas;

  @Value("${app.backup.directory:.runtime/backups}")
  private String directory;

  @Value("${app.backup.command:C:/Program Files/MySQL/MySQL Server 5.7/bin/mysqldump.exe}")
  private String command;

  @Value("${app.backup.enabled:true}")
  private boolean enabled;

  @Value("${DB_HOST:127.0.0.1}")
  private String host;

  @Value("${DB_PORT:3306}")
  private String port;

  @Value("${DB_NAME:lab_manager}")
  private String databaseName;

  @Value("${spring.datasource.username}")
  private String username;

  @Value("${spring.datasource.password}")
  private String password;

  @Value("${app.support-key:}")
  private String supportKey;

  @Value("${app.assessment.media-directory:.runtime/assessment-media}")
  private String assessmentMediaDirectory;

  private volatile String lastError = "";

  public BackupService(Database database, AccessControl access, BackupReplicaService replicas) {
    this.database = database;
    this.access = access;
    this.replicas = replicas;
  }

  public Map<String, Object> list() throws Exception {
    access.administrator();
    return Map.of(
        "enabled",
        enabled,
        "scheduledAt",
        "每天 02:00（北京时间）",
        "lastError",
        lastError,
        "replica",
        replicas.status(root()),
        "backups",
        archives().stream()
            .map(
                file -> {
                  try {
                    return Map.of(
                        "filename",
                        file.getFileName().toString(),
                        "bytes",
                        Files.size(file),
                        "createdAt",
                        Files.getLastModifiedTime(file).toInstant().toString());
                  } catch (Exception error) {
                    throw new IllegalStateException(error);
                  }
                })
            .toList());
  }

  private Path root() throws Exception {
    Path root = Path.of(directory).toAbsolutePath().normalize();
    Files.createDirectories(root);
    return root;
  }

  private List<Path> archives() throws Exception {
    try (var files = Files.list(root())) {
      return files
          .filter(
              file ->
                  file.getFileName()
                          .toString()
                          .matches("backup-[0-9]{8}-[0-9]{6}-[a-f0-9]{8}\\.zip")
                      && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
          .sorted(
              Comparator.comparing(
                      (Path file) -> {
                        try {
                          return Files.getLastModifiedTime(file);
                        } catch (java.io.IOException error) {
                          throw new IllegalStateException(error);
                        }
                      })
                  .reversed()
                  .thenComparing(Path::toString, Comparator.reverseOrder()))
          .toList();
    }
  }

  public Path download(String filename) throws Exception {
    access.administrator();
    if (!filename.matches("backup-[0-9]{8}-[0-9]{6}-[a-f0-9]{8}\\.zip"))
      throw new BusinessException("备份名称无效");
    Path file = root().resolve(filename).normalize();
    if (!file.startsWith(root()) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
      throw new BusinessException(HttpStatus.NOT_FOUND, "备份文件不存在");
    return file;
  }

  public Map<String, Object> manual() throws Exception {
    access.administrator();
    var backup = create();
    access.audit("backup", "database", 1);
    return Map.of("filename", backup.filename(), "replicaCreated", backup.replicaCreated());
  }

  @Scheduled(cron = "0 0 2 * * *", zone = "Asia/Shanghai")
  public void scheduled() {
    if (!enabled) return;
    try {
      create();
    } catch (Exception error) {
      lastError = "自动备份失败，请检查备份工具、磁盘空间和数据库权限";
    }
  }

  private record CreatedBackup(String filename, boolean replicaCreated) {}

  private synchronized CreatedBackup create() throws Exception {
    String stamp =
        ZonedDateTime.now(ZoneId.of("Asia/Shanghai"))
            .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    String filename =
        "backup-" + stamp + "-" + UUID.randomUUID().toString().substring(0, 8) + ".zip";
    Path folder = root(),
        sql = Files.createTempFile(folder, "dump-", ".sql"),
        stderr = Files.createTempFile(folder, "dump-", ".log"),
        temporary = folder.resolve(filename + ".part");
    try {
      ProcessBuilder builder =
          new ProcessBuilder(
              command,
              "--host=" + host,
              "--port=" + port,
              "--user=" + username,
              "--protocol=TCP",
              "--default-character-set=utf8mb4",
              "--single-transaction",
              "--no-tablespaces",
              "--set-gtid-purged=OFF",
              "--triggers",
              "--hex-blob",
              // Restoring a backup must not bring back expired or superseded passwords.
              "--ignore-table=" + databaseName + ".assessment_access_secrets",
              databaseName);
      builder.environment().put("MYSQL_PWD", password);
      builder.redirectOutput(sql.toFile());
      builder.redirectError(stderr.toFile());
      Process process = builder.start();
      if (!process.waitFor(90, TimeUnit.SECONDS)) {
        process.destroyForcibly();
        process.waitFor(5, TimeUnit.SECONDS);
        throw new BusinessException("备份超时，请检查数据库连接");
      }
      if (process.exitValue() != 0 || Files.size(sql) == 0)
        throw new BusinessException("备份失败，请检查备份工具及数据库权限");
      try (var zip = new ZipOutputStream(Files.newOutputStream(temporary))) {
        zip.putNextEntry(new ZipEntry("database.sql"));
        Files.copy(sql, zip);
        zip.closeEntry();
        Path mediaRoot = Path.of(assessmentMediaDirectory).toAbsolutePath().normalize();
        if (Files.isDirectory(mediaRoot))
          try (var images = Files.walk(mediaRoot)) {
            for (Path image :
                images
                    .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .toList()) {
              zip.putNextEntry(
                  new ZipEntry(
                      "assessment-media/"
                          + mediaRoot.relativize(image).toString().replace('\\', '/')));
              Files.copy(image, zip);
              zip.closeEntry();
            }
          }
        zip.putNextEntry(new ZipEntry("support.key"));
        zip.write(supportKey.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
        zip.putNextEntry(new ZipEntry("manifest.json"));
        zip.write(
            database
                .json(
                    Map.of(
                        "database",
                        databaseName,
                        "mysqlVersion",
                        database.one("SELECT VERSION() version").get("version"),
                        "createdAt",
                        Instant.now().toString(),
                        "includesSupportKey",
                        !supportKey.isBlank()))
                .getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
      }
      Path archive = folder.resolve(filename);
      Files.move(temporary, archive, StandardCopyOption.ATOMIC_MOVE);
      var backups = archives();
      for (var expired : backups.stream().skip(14).toList())
        if (expired.toAbsolutePath().normalize().startsWith(folder)) Files.delete(expired);
      lastError = "";
      return new CreatedBackup(filename, replicas.replicate(archive));
    } catch (Exception error) {
      lastError = "备份失败，请检查备份工具、磁盘空间和数据库权限";
      throw error;
    } finally {
      Files.deleteIfExists(sql);
      Files.deleteIfExists(stderr);
      Files.deleteIfExists(temporary);
    }
  }
}
