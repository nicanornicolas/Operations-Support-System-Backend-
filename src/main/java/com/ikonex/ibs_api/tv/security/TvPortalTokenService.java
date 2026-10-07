package com.ikonex.ibs_api.tv.security;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.tv.exception.TvApiException;
import com.ikonex.ibs_api.tv.exception.TvErrorCodes;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;

/**
 * Issues and verifies the short-lived TV captive-portal token (BACKEND_API_CONCERNS #13).
 * <p>
 * Format: {@code base64url(json claims) + "." + base64url(HMAC-SHA256(secret, first part))}.
 * Claims bind {@code v} (version 1), {@code c} company code, {@code s} station
 * (code or numeric id, nullable), {@code r} serving router id (nullable), {@code m}
 * normalized MAC ({@code AA:BB:CC:DD:EE:FF}), {@code p} normalized phone
 * ({@code 2547XXXXXXXX}/{@code 2541XXXXXXXX}), {@code iat} and {@code exp} (epoch seconds).
 * <p>
 * Secret: {@code tv.portal-token.secret} (env {@code TV_PORTAL_TOKEN_SECRET}), at least
 * 32 characters, supplied by the environment in every profile (nothing is committed).
 * Under {@code prod}/{@code production}/{@code uat} a missing or short secret fails
 * application startup; elsewhere it fails closed per request with
 * 503 {@code TV_PORTAL_TOKEN_NOT_CONFIGURED}.
 */
@Slf4j
@Service
public class TvPortalTokenService {

    public static final String HEADER = "X-TV-Portal-Token";
    static final int MIN_SECRET_LENGTH = 32;
    private static final int VERSION = 1;
    private static final long DEVICE_TOKEN_TTL_SECONDS = 15 * 60;
    private static final String DEVICE_TOKEN_DOMAIN = "tv-device:";

    private final ObjectMapper objectMapper;
    private final Environment environment;
    private final String secret;
    private final long ttlMinutes;
    private final Clock clock;

    @Autowired
    public TvPortalTokenService(ObjectMapper objectMapper,
                                Environment environment,
                                @Value("${tv.portal-token.secret:}") String secret,
                                @Value("${tv.portal-token.ttl-minutes:30}") long ttlMinutes) {
        this(objectMapper, environment, secret, ttlMinutes, Clock.systemUTC());
    }

    TvPortalTokenService(ObjectMapper objectMapper, Environment environment, String secret, long ttlMinutes, Clock clock) {
        this.objectMapper = objectMapper;
        this.environment = environment;
        this.secret = secret == null ? "" : secret.trim();
        this.ttlMinutes = ttlMinutes <= 0 ? 30 : ttlMinutes;
        this.clock = clock;
    }

    @PostConstruct
    void validateAtStartup() {
        if (secretUsable()) {
            return;
        }
        if (environment != null && environment.acceptsProfiles(Profiles.of("prod", "production", "uat"))) {
            throw new IllegalStateException("tv.portal-token.secret (TV_PORTAL_TOKEN_SECRET) must be set to at least "
                    + MIN_SECRET_LENGTH + " characters in prod/uat");
        }
        log.warn("[TV-PORTAL] tv.portal-token.secret is not configured; TV portal tokens are disabled (fail closed)");
    }

    public long ttlMinutes() {
        return ttlMinutes;
    }

    public IssuedToken issue(String companyCode, String station, Long routerId, String mac, String phone) {
        requireSecret();
        long now = clock.instant().getEpochSecond();
        Claims claims = new Claims(VERSION, companyCode, station, routerId, mac, phone, now, now + ttlMinutes * 60);
        try {
            String payload = b64(objectMapper.writeValueAsBytes(claims));
            return new IssuedToken(payload + "." + b64(sign(payload)), Instant.ofEpochSecond(claims.exp()), claims);
        } catch (Exception e) {
            throw new IllegalStateException("Could not issue TV portal token", e);
        }
    }

    /**
     * Verifies signature, version and expiry. Throws 401 {@code TV_PORTAL_TOKEN_INVALID}
     * for anything malformed or tampered and 401 {@code TV_PORTAL_TOKEN_EXPIRED} after {@code exp}.
     */
    public Claims verify(String token) {
        requireSecret();
        if (token == null || token.isBlank()) {
            throw invalid();
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            throw invalid();
        }
        byte[] presented;
        try {
            presented = Base64.getUrlDecoder().decode(parts[1]);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (!MessageDigest.isEqual(sign(parts[0]), presented)) {
            throw invalid();
        }
        Claims claims;
        try {
            claims = objectMapper.readValue(Base64.getUrlDecoder().decode(parts[0]), Claims.class);
        } catch (Exception e) {
            throw invalid();
        }
        if (claims.v() != VERSION || isBlank(claims.c()) || isBlank(claims.m()) || isBlank(claims.p())) {
            throw invalid();
        }
        if (clock.instant().getEpochSecond() >= claims.exp()) {
            throw new TvApiException(HttpStatus.UNAUTHORIZED, TvErrorCodes.PORTAL_TOKEN_EXPIRED,
                    "TV portal token expired; verify the device again");
        }
        return claims;
    }

    /**
     * Short-lived proof that a MAC was picked from the serving router's live lease list.
     * Lets the portal send a device the customer chose without ever holding its full MAC.
     * Format: {@code base64url("routerId|MAC|exp") + "." + base64url(HMAC)}; the signature
     * is domain-separated from portal tokens.
     */
    public String issueDeviceToken(Long routerId, String mac) {
        requireSecret();
        long exp = clock.instant().getEpochSecond() + DEVICE_TOKEN_TTL_SECONDS;
        String payload = b64(((routerId == null ? "" : routerId) + "|" + mac + "|" + exp).getBytes(StandardCharsets.UTF_8));
        return payload + "." + b64(sign(DEVICE_TOKEN_DOMAIN + payload));
    }

    /** 422 {@code TV_DEVICE_TOKEN_INVALID} for a tampered, malformed or expired token. */
    public PickedDevice verifyDeviceToken(String token) {
        requireSecret();
        try {
            String[] parts = token.trim().split("\\.");
            if (parts.length == 2 && MessageDigest.isEqual(sign(DEVICE_TOKEN_DOMAIN + parts[0]),
                    Base64.getUrlDecoder().decode(parts[1]))) {
                String[] fields = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8).split("\\|");
                if (fields.length == 3 && clock.instant().getEpochSecond() < Long.parseLong(fields[2])) {
                    return new PickedDevice(fields[0].isEmpty() ? null : Long.valueOf(fields[0]), fields[1]);
                }
            }
        } catch (RuntimeException malformed) {
            // falls through
        }
        throw new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.DEVICE_TOKEN_INVALID,
                "The device list expired; refresh it and pick your TV again");
    }

    private boolean secretUsable() {
        return secret.length() >= MIN_SECRET_LENGTH;
    }

    private void requireSecret() {
        if (!secretUsable()) {
            throw new TvApiException(HttpStatus.SERVICE_UNAVAILABLE, TvErrorCodes.PORTAL_TOKEN_NOT_CONFIGURED,
                    "TV portal sign-in is not configured on this server");
        }
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static TvApiException invalid() {
        return new TvApiException(HttpStatus.UNAUTHORIZED, TvErrorCodes.PORTAL_TOKEN_INVALID,
                "TV portal token is invalid");
    }

    /** Signed claims. Short names keep the header small. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Claims(int v, String c, String s, Long r, String m, String p, long iat, long exp) {
    }

    public record PickedDevice(Long routerId, String mac) {
    }

    public record IssuedToken(String token, Instant expiresAt, Claims claims) {
    }
}
