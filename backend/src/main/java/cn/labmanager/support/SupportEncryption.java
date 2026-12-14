package cn.labmanager.support;

import cn.labmanager.common.BusinessException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

import javax.crypto.Cipher;
import javax.crypto.spec.*;

@Component
public class SupportEncryption {
    private final byte[] key;

    public record EncryptedPayload(byte[] ciphertext, byte[] nonce, byte[] tag) {}

    public SupportEncryption(@Value("${app.support-key}") String encodedKey) {
        this.key = encodedKey.isBlank() ? new byte[0] : Base64.getDecoder().decode(encodedKey);
        if (key.length != 0 && key.length != 32)
            throw new IllegalStateException("SUPPORT_KEY 必须是 Base64 编码的 32 字节密钥");
    }

    private Cipher cipher(int mode, long studentId, byte[] nonce) throws GeneralSecurityException {
        if (key.length == 0)
            throw new BusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE, "关怀档案尚未配置加密密钥，请设置 SUPPORT_KEY 后重启服务");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(("student-support-v1:" + studentId).getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    public EncryptedPayload encrypt(long studentId, String plaintext) {
        try {
            byte[] nonce = new byte[12];
            new SecureRandom().nextBytes(nonce);
            byte[] encrypted =
                    cipher(Cipher.ENCRYPT_MODE, studentId, nonce)
                            .doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new EncryptedPayload(
                    Arrays.copyOf(encrypted, encrypted.length - 16),
                    nonce,
                    Arrays.copyOfRange(encrypted, encrypted.length - 16, encrypted.length));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Encryption failed", exception);
        }
    }

    public String decrypt(long studentId, byte[] ciphertext, byte[] nonce, byte[] tag) {
        try {
            byte[] combined = Arrays.copyOf(ciphertext, ciphertext.length + tag.length);
            System.arraycopy(tag, 0, combined, ciphertext.length, tag.length);
            return new String(
                    cipher(Cipher.DECRYPT_MODE, studentId, nonce).doFinal(combined),
                    StandardCharsets.UTF_8);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Support archive authentication failed", exception);
        }
    }
}
