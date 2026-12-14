package cn.labmanager.support;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.Base64;

class SupportEncryptionTest {
    private final SupportEncryption encryption =
            new SupportEncryption(Base64.getEncoder().encodeToString(new byte[32]));

    @Test
    void encryptionRoundTripAndFreshNonce() {
        var first = encryption.encrypt(21, "仅用于教学支持");
        var second = encryption.encrypt(21, "仅用于教学支持");
        assertEquals(
                "仅用于教学支持", encryption.decrypt(21, first.ciphertext(), first.nonce(), first.tag()));
        assertFalse(java.util.Arrays.equals(first.nonce(), second.nonce()));
    }

    @Test
    void movingEncryptedRecordToAnotherStudentFails() {
        var payload = encryption.encrypt(21, "private");
        assertThrows(
                IllegalStateException.class,
                () -> encryption.decrypt(22, payload.ciphertext(), payload.nonce(), payload.tag()));
    }

    @Test
    void modifiedCiphertextFailsAuthentication() {
        var payload = encryption.encrypt(21, "private");
        payload.ciphertext()[0] ^= 1;
        assertThrows(
                IllegalStateException.class,
                () -> encryption.decrypt(21, payload.ciphertext(), payload.nonce(), payload.tag()));
    }
}
