package com.ikonex.ibs_api.bulkalerts.core.support;

import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM encryption for stored secrets (API keys, SMTP passwords, queued
 * OTP bodies). The key is derived (SHA-256) from bulkalerts.encryption-key,
 * falling back to the application's existing encryption.secret-key.
 * Ciphertext format: "v1:" + base64(iv || ciphertext+tag).
 */
@Slf4j
@Component
public class SecretCipher {

    private static final String PREFIX = "v1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public SecretCipher(@Value("${bulkalerts.encryption-key:${encryption.secret-key:}}") String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            log.error("[BulkAlerts] No encryption key configured (bulkalerts.encryption-key / ENCRYPTION_SECRET_KEY). "
                    + "Saving SMS/email credentials will be refused until one is set.");
            this.key = null;
        } else {
            this.key = new SecretKeySpec(sha256(rawKey), "AES");
        }
    }

    public String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) {
            return plain;
        }
        requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not encrypt secret", e);
        }
    }

    /**
     * @throws BulkAlertException when the value cannot be decrypted (usually the
     *                            encryption key changed since it was saved)
     */
    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) {
            return stored;
        }
        requireKey();
        if (!stored.startsWith(PREFIX)) {
            throw BulkAlertException.unavailable("SECRET_UNREADABLE",
                    "A stored credential is not in the expected encrypted format. Re-enter it in the setup.");
        }
        try {
            byte[] data = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            ByteBuffer buffer = ByteBuffer.wrap(data);
            byte[] iv = new byte[IV_BYTES];
            buffer.get(iv);
            byte[] encrypted = new byte[buffer.remaining()];
            buffer.get(encrypted);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException | java.nio.BufferUnderflowException e) {
            throw BulkAlertException.unavailable("SECRET_UNREADABLE",
                    "A stored credential could not be decrypted (was the encryption key changed?). Re-enter it in the setup.");
        }
    }

    /** "****k3f9" style mask for API responses; never returns the secret itself. */
    public static String mask(String plain) {
        if (plain == null || plain.isEmpty()) {
            return null;
        }
        String tail = plain.length() > 4 ? plain.substring(plain.length() - 4) : "";
        return "****" + tail;
    }

    private void requireKey() {
        if (key == null) {
            throw BulkAlertException.unavailable("ENCRYPTION_NOT_CONFIGURED",
                    "Credential encryption is not configured on the server (set ENCRYPTION_SECRET_KEY).");
        }
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
