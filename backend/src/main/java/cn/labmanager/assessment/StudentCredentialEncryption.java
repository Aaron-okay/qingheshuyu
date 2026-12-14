package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class StudentCredentialEncryption {
  private static final int NONCE_BYTES = 12;
  private static final int TAG_BITS = 128;
  private final SecretKeySpec key;
  private final SecureRandom random = new SecureRandom();

  StudentCredentialEncryption(@Value("${app.support-key}") String encodedKey) {
    key = encodedKey.isBlank() ? null : deriveKey(Base64.getDecoder().decode(encodedKey));
  }

  private static SecretKeySpec deriveKey(byte[] rootKey) {
    try {
      var derivation = Mac.getInstance("HmacSHA256");
      derivation.init(new SecretKeySpec(rootKey, "HmacSHA256"));
      // Use a separate encryption key from the one that protects the support profiles.
      return new SecretKeySpec(
          derivation.doFinal(
              "lab-manager:student-credential-archive:v1".getBytes(StandardCharsets.UTF_8)),
          "AES");
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("无法初始化学生口令加密密钥", exception);
    }
  }

  boolean available() {
    return key != null;
  }

  void requireAvailable() {
    if (!available())
      throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "服务器尚未配置口令归档加密密钥，可改为仅本次导出");
  }

  byte[] encrypt(long batchId, long studentId, String payload) {
    byte[] nonce = new byte[NONCE_BYTES];
    random.nextBytes(nonce);
    try {
      byte[] encrypted =
          cipher(Cipher.ENCRYPT_MODE, batchId, studentId, nonce)
              .doFinal(payload.getBytes(StandardCharsets.UTF_8));
      return ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("口令归档加密失败", exception);
    }
  }

  String decrypt(long batchId, long studentId, byte[] encrypted) {
    if (encrypted.length < NONCE_BYTES + TAG_BITS / Byte.SIZE)
      throw new IllegalStateException("口令归档内容无效");
    var buffer = ByteBuffer.wrap(encrypted);
    byte[] nonce = new byte[NONCE_BYTES];
    byte[] ciphertext = new byte[encrypted.length - NONCE_BYTES];
    buffer.get(nonce).get(ciphertext);
    try {
      return new String(
          cipher(Cipher.DECRYPT_MODE, batchId, studentId, nonce).doFinal(ciphertext),
          StandardCharsets.UTF_8);
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("口令归档校验失败", exception);
    }
  }

  private Cipher cipher(int mode, long batchId, long studentId, byte[] nonce)
      throws GeneralSecurityException {
    requireAvailable();
    var cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
    cipher.updateAAD((batchId + ":" + studentId).getBytes(StandardCharsets.UTF_8));
    return cipher;
  }
}
