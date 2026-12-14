package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StudentCredentialEncryptionTest {
  private final StudentCredentialEncryption encryption =
      new StudentCredentialEncryption(Base64.getEncoder().encodeToString(new byte[32]));

  @Test
  void encryptsWithRandomNoncesAndBindsEachCiphertextToItsBatchAndStudent() {
    String credential = "本地测试口令";
    byte[] ciphertext = encryption.encrypt(12, 51, credential);
    byte[] secondCiphertext = encryption.encrypt(12, 51, credential);

    assertEquals(credential, encryption.decrypt(12, 51, ciphertext));
    assertFalse(Arrays.equals(ciphertext, secondCiphertext));
    assertThrows(IllegalStateException.class, () -> encryption.decrypt(13, 51, ciphertext));
    assertThrows(IllegalStateException.class, () -> encryption.decrypt(12, 52, ciphertext));
    ciphertext[ciphertext.length - 1] ^= 1;
    assertThrows(IllegalStateException.class, () -> encryption.decrypt(12, 51, ciphertext));
  }

  @Test
  void retentionDefaultsToSevenDaysAndAcceptsExplicitOptOut() {
    var archives =
        new StudentCredentialArchives(
            mock(Database.class), mock(AccessControl.class), encryption, new ObjectMapper());
    assertEquals(7, archives.retentionDays(Map.of()));
    assertEquals(0, archives.retentionDays(Map.of("retentionDays", 0)));
    assertEquals(30, archives.retentionDays(Map.of("retentionDays", 30)));
    assertThrows(
        BusinessException.class, () -> archives.retentionDays(Map.of("retentionDays", 31)));
    assertThrows(
        BusinessException.class, () -> archives.retentionDays(Map.of("retentionDays", -1)));
  }
}
