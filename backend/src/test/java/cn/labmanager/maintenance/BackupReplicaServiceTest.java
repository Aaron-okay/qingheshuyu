package cn.labmanager.maintenance;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BackupReplicaServiceTest {
  @TempDir Path exercise;

  @Test
  void noReplicaConfigurationDoesNotInterruptPrimaryBackups() throws Exception {
    var archive = Files.createFile(exercise.resolve("backup-20261201-020000-11223344.zip"));
    var service = new BackupReplicaService("", "", "unused");
    assertEquals("disabled", service.status(exercise).get("state"));
    assertFalse(service.replicate(archive));
    assertTrue(Files.exists(archive));
  }

  @Test
  void missingMountMarkerNeverCreatesACopy() throws Exception {
    var primary = Files.createDirectory(exercise.resolve("primary"));
    var target = Files.createDirectory(exercise.resolve("target"));
    var certificate = Files.createFile(exercise.resolve("recipient.crt"));
    var archive = Files.createFile(primary.resolve("backup-20261201-020000-11223344.zip"));
    var service = new BackupReplicaService(target.toString(), certificate.toString(), "not-called");
    assertEquals("error", service.status(primary).get("state"));
    assertFalse(service.replicate(archive));
    try (var files = Files.list(target)) {
      assertEquals(0, files.count());
    }
  }

  @Test
  void onlyCompletedReplicasAppearAndTempFilesAreRemovedAfterFailure() throws Exception {
    var primary = Files.createDirectory(exercise.resolve("primary"));
    var target = Files.createDirectory(exercise.resolve("target"));
    Files.createFile(target.resolve(".qinghe-backup-target"));
    Files.createFile(target.resolve("backup-20261201-020000-11223344.zip"));
    Files.createFile(target.resolve("backup-20261201-020000-11223344.zip.p7m.part"));
    var certificate = Files.createFile(exercise.resolve("recipient.crt"));
    var archive = Files.createFile(primary.resolve("backup-20261201-020000-11223344.zip"));
    var service = new BackupReplicaService(target.toString(), certificate.toString(),
        exercise.resolve("missing-openssl").toString());
    assertEquals("waiting", service.status(primary).get("state"));
    Files.createFile(target.resolve("backup-20261201-020000-11223344.zip.p7m"));
    assertEquals("ready", service.status(primary).get("state"));
    assertFalse(service.replicate(archive));
    assertEquals("error", service.status(primary).get("state"));
    assertTrue(Files.exists(archive));
    try (var files = Files.list(target)) {
      assertTrue(files.noneMatch(path -> path.getFileName().toString().startsWith(".qinghe-")
          && path.getFileName().toString().endsWith(".part")));
    }
  }
}
