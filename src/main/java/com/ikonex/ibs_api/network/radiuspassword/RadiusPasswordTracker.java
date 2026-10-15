package com.ikonex.ibs_api.network.radiuspassword;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Remembers which RADIUS password each router was last given, by fingerprint only, and tells
 * whether that is still the server's password.
 * <p>
 * The fingerprint is the first 8 hex digits of SHA-256 of the password: the same value the ops
 * scripts print (printf %s "$secret" | sha256sum | cut -c1-8), so the dashboard and the server
 * can be compared by eye.
 */
@Component
@Slf4j
public class RadiusPasswordTracker {

    public enum Status {
        /** The router was given the password the server uses now. */
        CURRENT,
        /** The router was given another password: the server refuses every sign-in from it. */
        OUT_OF_DATE,
        /** Not recorded: set up before tracking started, and not reprovisioned since. */
        UNKNOWN
    }

    private final JdbcTemplate jdbcTemplate;
    private final String currentFingerprint;

    public RadiusPasswordTracker(JdbcTemplate jdbcTemplate,
                               @Value("${radius.client.secret:${RADIUS_CLIENT_SECRET:${RADIUS_SHARED_SECRET:${RADIUS_NAS_SECRET:}}}}")
                               String secret) {
        this.jdbcTemplate = jdbcTemplate;
        this.currentFingerprint = fingerprint(secret);
    }

    /** Fingerprint of the password the server uses now; null when none is configured. */
    public String currentFingerprint() {
        return currentFingerprint;
    }

    public Status statusOf(String routerFingerprint) {
        if (routerFingerprint == null || routerFingerprint.isBlank() || currentFingerprint == null) {
            return Status.UNKNOWN;
        }
        return routerFingerprint.equals(currentFingerprint) ? Status.CURRENT : Status.OUT_OF_DATE;
    }

    /** Records that the router was just given the server's current password. Never throws. */
    public void recordCurrent(Long routerIdxno, String source) {
        record(routerIdxno, currentFingerprint, source);
    }

    /** Records that the router was given this password (e.g. one typed in by a person). Never throws. */
    public void recordGiven(Long routerIdxno, String secret, String source) {
        record(routerIdxno, fingerprint(secret), source);
    }

    /** {@link #recordGiven} for a network_device, through its link to the router record. */
    public void recordGivenToDevice(Long deviceId, String secret, String source) {
        if (deviceId == null) {
            return;
        }
        try {
            jdbcTemplate.queryForList("SELECT router_id FROM network_device WHERE id = ? AND router_id IS NOT NULL",
                    Long.class, deviceId).stream().findFirst().ifPresent(router -> recordGiven(router, secret, source));
        } catch (RuntimeException ex) {
            log.warn("[RADIUS-PASSWORD] could not find the router of device {}: {}", deviceId, ex.getMessage());
        }
    }

    private void record(Long routerIdxno, String fingerprint, String source) {
        if (routerIdxno == null || fingerprint == null) {
            return;
        }
        try {
            jdbcTemplate.update("""
                    UPDATE network_routers
                    SET radius_secret_fp = ?, radius_secret_set_at = now(), radius_secret_set_by = ?
                    WHERE idxno = ?
                    """, fingerprint, source, routerIdxno);
        } catch (RuntimeException ex) {
            log.warn("[RADIUS-PASSWORD] could not record the password given to router {}: {}", routerIdxno, ex.getMessage());
        }
    }

    public static String fingerprint(String secret) {
        if (secret == null || secret.isBlank()) {
            return null;
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
