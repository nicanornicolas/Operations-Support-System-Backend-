package com.ikonex.ibs_api.networkdevice.portal;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Signs and checks router public ids for the hotspot portal (blueprint 6.4, 13.13 item 3).
 * The key is a platform secret from the environment, never stored with company data. A
 * previous key may be configured so pages issued before a key change keep working until
 * every router has its new page.
 */
@Slf4j
@Component
public class RouterIdSigner {

    static final String MODE_PROPERTY = "hotspot.router-id.mode";
    private static final int MIN_KEY_LENGTH = 32;

    private final String key;
    private final String previousKey;
    private final PortalRouterMode mode;

    public RouterIdSigner(@Value("${hotspot.router-id.signing-key:}") String key,
                          @Value("${hotspot.router-id.previous-signing-key:}") String previousKey,
                          @Value("${" + MODE_PROPERTY + ":ACCEPT}") String mode) {
        this.key = key == null ? "" : key.trim();
        this.previousKey = previousKey == null ? "" : previousKey.trim();
        this.mode = PortalRouterMode.parse(MODE_PROPERTY, mode);
    }

    @PostConstruct
    void validate() {
        if (!key.isEmpty() && key.length() < MIN_KEY_LENGTH) {
            throw new IllegalStateException("hotspot.router-id.signing-key must be at least " + MIN_KEY_LENGTH + " characters");
        }
        if (!previousKey.isEmpty() && previousKey.length() < MIN_KEY_LENGTH) {
            throw new IllegalStateException("hotspot.router-id.previous-signing-key must be at least " + MIN_KEY_LENGTH + " characters");
        }
        if (mode == PortalRouterMode.REQUIRE && key.isEmpty()) {
            throw new IllegalStateException(MODE_PROPERTY + "=REQUIRE needs hotspot.router-id.signing-key");
        }
        log.info("[Hotspot] {}={} signingKey={}", MODE_PROPERTY, mode, key.isEmpty() ? "not set" : "set");
    }

    public PortalRouterMode mode() {
        return mode;
    }

    /** False until a signing key is configured: no login page can be issued. */
    public boolean canSign() {
        return !key.isEmpty();
    }

    public String sign(UUID routerPublicId) {
        if (!canSign()) {
            throw new IllegalStateException("hotspot.router-id.signing-key is not configured");
        }
        return hmac(key, routerPublicId);
    }

    /** The router id when {@code rid} is a well-formed id and {@code sig} is its signature. */
    public Optional<UUID> verify(String rid, String sig) {
        if (rid == null || sig == null || sig.isBlank()) {
            return Optional.empty();
        }
        UUID id;
        try {
            id = UUID.fromString(rid.trim());
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
        byte[] presented = sig.trim().getBytes(StandardCharsets.US_ASCII);
        boolean valid = (!key.isEmpty() && matches(hmac(key, id), presented))
                || (!previousKey.isEmpty() && matches(hmac(previousKey, id), presented));
        return valid ? Optional.of(id) : Optional.empty();
    }

    private static boolean matches(String expected, byte[] presented) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), presented);
    }

    private static String hmac(String secret, UUID id) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(id.toString().getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is unavailable", ex);
        }
    }
}
