package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AssessmentMediaTest {
  @TempDir Path directory;

  @Test
  void imagesUseOpaqueServerPathsAndPreserveOriginalBytes() {
    var access = mock(AccessControl.class);
    when(access.user()).thenReturn(new CurrentUser(7, "teacher", "教师", "teacher", false));
    var service = new AssessmentMediaService(mock(Database.class), access, directory.toString());
    byte[] png =
        Base64.getDecoder()
            .decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aF9sAAAAASUVORK5CYII=");
    var saved = service.store("题目.png", png);
    String id = saved.get("url").toString().replace("/api/assessment-media/", "");
    assertTrue(id.matches("[a-f0-9]{32}"));
    assertArrayEquals(png, service.read(id));
  }

  @Test
  void executableOrOversizedPayloadCannotBeServedAsAnImage() {
    assertThrows(
        BusinessException.class,
        () ->
            AssessmentMediaService.validate(
                "<svg onload='alert(1)'/>".getBytes(StandardCharsets.UTF_8)));
    assertThrows(
        BusinessException.class,
        () -> AssessmentMediaService.validate(new byte[4 * 1024 * 1024 + 1]));
  }
}
