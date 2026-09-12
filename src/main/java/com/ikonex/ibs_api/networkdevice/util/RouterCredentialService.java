package com.ikonex.ibs_api.networkdevice.util;

import com.ikonex.ibs_api.notification.util.EncryptionUtil; // Legacy ECB cipher
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.function.Consumer;

@Component
@RequiredArgsConstructor
@Slf4j
public class RouterCredentialService {

    private static final int AES_BLOCK_SIZE_BYTES = 16;

    private static final int MAX_PASSWORD_LENGTH = 256;

    private final AesEncryptionUtil aesEncryptionUtil;    // Modern: AES-256-GCM
    private final EncryptionUtil legacyEncryptionUtil;    // Legacy: AES-ECB/PKCS5

    /**
     * Decrypts router passwords transparently across cipher versions.
     * <p>
     * Tries modern AES-256-GCM first. If the ciphertext was produced by the
     * legacy AES-ECB cipher (or an older key), GCM fails its authentication tag
     * and the method falls back to the legacy cipher. When the legacy path
     * succeeds, {@code onMigrated} is invoked with the freshly re-encrypted
     * GCM ciphertext so the database can be upgraded opportunistically with
     * zero downtime.
     *
     * @param ciphertext the stored (base64) encrypted router password
     * @param onMigrated consumer invoked with the new GCM ciphertext when a legacy row was upgraded
     * @return the recovered plaintext password
     */
    public String decryptWithFallback(String ciphertext, Consumer<String> onMigrated) {
        if (ciphertext == null || ciphertext.trim().isEmpty()) {
            log.error("CRITICAL: Missing stored router password. Router credentials must be re-entered.");
            throw new RuntimeException("Unrecoverable credential decryption failure");
        }

        // 1. Primary Attempt: Modern AES-256-GCM (authenticated, fails fast on legacy/old-key bytes)
        try {
            return aesEncryptionUtil.decrypt(ciphertext);
        } catch (Exception gcmException) {
            log.debug("GCM decryption failed for ciphertext; attempting legacy cipher fallback...", gcmException);
        }

        /*
         * 2. Hardening guard: legacy AES-ECB/PKCS5 output is always a non-zero
         * multiple of the 16-byte block size. Values that are not block-aligned
         * cannot have been produced by the legacy cipher, so attempting to
         * decrypt them would risk padding-coincidence garbage. This protects
         * modern GCM rows from a false-positive fallback.
         */
        if (!isLegacyBlockAligned(ciphertext)) {
            log.error("CRITICAL: Failed to decrypt ciphertext using both AES-GCM and Legacy AES ciphers. "
                    + "Router credentials must be re-entered.");
            throw new RuntimeException("Unrecoverable credential decryption failure");
        }

        // 3. Fallback Attempt: Legacy AES-ECB
        try {
            String plaintext = legacyEncryptionUtil.decrypt(ciphertext);

            /*
             * 4. Plausibility gate: ECB carries no MAC, so a padding-coincidence
             * decrypt can return random garbage. Such a value must never be
             * re-encrypted and persisted over the original ciphertext, or the
             * last recoverable copy of the credential would be destroyed.
             */
            if (!isPlausibleRouterPassword(plaintext)) {
                log.error("CRITICAL: Legacy ciphertext decrypted to an implausible password "
                        + "(padding coincidence or malformed row). Original ciphertext preserved for recovery.");
                throw new RuntimeException("Unrecoverable credential decryption failure");
            }

            log.info("LEGACY CIPHERTEXT DETECTED: Successfully decrypted using fallback cipher. "
                    + "Triggering opportunistic re-encryption to GCM...");

            // 5. Opportunistic Upgrade: Re-encrypt with modern GCM and trigger database save
            if (onMigrated != null) {
                try {
                    String newGcmCiphertext = aesEncryptionUtil.encrypt(plaintext);
                    onMigrated.accept(newGcmCiphertext);
                    log.info("Successfully migrated router ciphertext to AES-256-GCM in database.");
                } catch (Exception saveEx) {
                    log.warn("Failed to persist upgraded GCM ciphertext, but plaintext was recovered: {}",
                            saveEx.getMessage());
                }
            }

            return plaintext;

        } catch (Exception legacyException) {
            log.error("CRITICAL: Failed to decrypt ciphertext using both AES-GCM and Legacy AES ciphers. "
                    + "Router credentials must be re-entered.", legacyException);
            throw new RuntimeException("Unrecoverable credential decryption failure", legacyException);
        }
    }

    private boolean isLegacyBlockAligned(String ciphertext) {
        try {
            byte[] decoded = Base64.getDecoder().decode(ciphertext);
            return decoded.length > 0 && decoded.length % AES_BLOCK_SIZE_BYTES == 0;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Cheap plausibility check for AES-ECB-recovered plaintext. Garbage produced
     * by padding coincidence is random bytes and almost always contains NUL or
     * control characters, while a real router password is short and printable.
     */
    private boolean isPlausibleRouterPassword(String plaintext) {
        if (plaintext == null || plaintext.isEmpty() || plaintext.length() > MAX_PASSWORD_LENGTH) {
            return false;
        }
        for (int i = 0; i < plaintext.length(); i++) {
            char c = plaintext.charAt(i);
            if (c == '\u0000') {
                return false;
            }
            if ((c < 0x20 || c == 0x7F) && c != '\t' && c != '\n' && c != '\r') {
                return false;
            }
        }
        return true;
    }
}