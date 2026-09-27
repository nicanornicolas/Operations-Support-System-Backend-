package com.ikonex.ibs_api.common.idempotency;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Claim-first idempotency store backed by {@code api_idempotency_cache}
 * (migration V2026092611).
 * <p>
 * Scope of a key is {@code (idempotency_key, principal_name, endpoint)}; the row
 * also stores the canonical {@code body_hash} of the first request. The protocol:
 * <ol>
 *   <li>{@link #claim} atomically inserts an in-progress row
 *       ({@code response_status IS NULL}). The unique constraint decides the winner,
 *       so two concurrent requests with one key can never both proceed.</li>
 *   <li>The winner does the work and calls {@link #complete} with the response to
 *       replay, or {@link #release} when nothing observable happened (so the same
 *       key may be retried).</li>
 *   <li>A loser gets {@link ClaimOutcome#REPLAY} (completed, same body),
 *       {@link ClaimOutcome#BODY_MISMATCH} (same key, different canonical body),
 *       or {@link ClaimOutcome#IN_PROGRESS}. An in-progress row older than the
 *       stale threshold (winner crashed) is taken over atomically.</li>
 * </ol>
 * Rows are kept for {@code idempotency.retention-hours} (default 24h) from
 * creation and then purged hourly. Callers that need dedupe beyond retention must
 * keep their own durable backstop (TV initiation uses the unique
 * {@code trigger_payments.idempotency_key}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdempotencyCacheService {

    private final JdbcTemplate jdbcTemplate;

    @Value("${idempotency.retention-hours:24}")
    private int retentionHours = 24;

    @Value("${idempotency.in-progress-stale-seconds:120}")
    private int inProgressStaleSeconds = 120;

    public enum ClaimOutcome { ACQUIRED, REPLAY, BODY_MISMATCH, IN_PROGRESS }

    public record Claim(ClaimOutcome outcome, CachedResponse cached) {
        static Claim of(ClaimOutcome outcome) {
            return new Claim(outcome, null);
        }
    }

    public record CachedResponse(int status, String body) {
    }

    /**
     * Atomically claims {@code (key, principal, endpoint)} for a request whose
     * canonical body hashes to {@code bodyHash}. Never throws for a lost race.
     */
    public Claim claim(String key, String principalName, String endpoint, String bodyHash) {
        // An expired row is treated as absent (the hourly purge may not have run yet).
        jdbcTemplate.update("""
                DELETE FROM api_idempotency_cache
                WHERE idempotency_key = ? AND principal_name = ? AND endpoint = ?
                  AND created_at < CURRENT_TIMESTAMP - make_interval(hours => ?)
                """, key, principalName, endpoint, retentionHours);

        int inserted = jdbcTemplate.update("""
                INSERT INTO api_idempotency_cache (
                    idempotency_key, principal_name, endpoint, request_hash, body_hash,
                    response_status, response_body, created_at
                )
                VALUES (?, ?, ?, ?, ?, NULL, NULL, CURRENT_TIMESTAMP)
                ON CONFLICT (idempotency_key, principal_name, endpoint) DO NOTHING
                """, key, principalName, endpoint, hash(key + "\n" + principalName + "\n" + endpoint), bodyHash);
        if (inserted == 1) {
            return Claim.of(ClaimOutcome.ACQUIRED);
        }

        List<StoredRow> rows = jdbcTemplate.query("""
                SELECT body_hash, response_status, response_body
                FROM api_idempotency_cache
                WHERE idempotency_key = ? AND principal_name = ? AND endpoint = ?
                """, (rs, rowNum) -> new StoredRow(
                        rs.getString("body_hash"),
                        (Integer) rs.getObject("response_status"),
                        rs.getString("response_body")),
                key, principalName, endpoint);
        if (rows.isEmpty()) {
            // The winner released its claim between our INSERT and SELECT: retry once.
            int retried = jdbcTemplate.update("""
                    INSERT INTO api_idempotency_cache (
                        idempotency_key, principal_name, endpoint, request_hash, body_hash,
                        response_status, response_body, created_at
                    )
                    VALUES (?, ?, ?, ?, ?, NULL, NULL, CURRENT_TIMESTAMP)
                    ON CONFLICT (idempotency_key, principal_name, endpoint) DO NOTHING
                    """, key, principalName, endpoint, hash(key + "\n" + principalName + "\n" + endpoint), bodyHash);
            return Claim.of(retried == 1 ? ClaimOutcome.ACQUIRED : ClaimOutcome.IN_PROGRESS);
        }

        StoredRow row = rows.get(0);
        // A legacy row without body_hash cannot prove the body matches: fail closed.
        if (row.bodyHash() == null || !row.bodyHash().equals(bodyHash)) {
            return Claim.of(ClaimOutcome.BODY_MISMATCH);
        }
        if (row.responseStatus() != null) {
            return new Claim(ClaimOutcome.REPLAY, new CachedResponse(row.responseStatus(), row.responseBody()));
        }
        int takenOver = jdbcTemplate.update("""
                UPDATE api_idempotency_cache
                SET created_at = CURRENT_TIMESTAMP
                WHERE idempotency_key = ? AND principal_name = ? AND endpoint = ?
                  AND response_status IS NULL
                  AND created_at < CURRENT_TIMESTAMP - make_interval(secs => ?)
                """, key, principalName, endpoint, inProgressStaleSeconds);
        if (takenOver == 1) {
            log.warn("[IDEMPOTENCY] Took over stale in-progress claim endpoint={} principal={}", endpoint, principalName);
            return Claim.of(ClaimOutcome.ACQUIRED);
        }
        return Claim.of(ClaimOutcome.IN_PROGRESS);
    }

    /** Records the response every later same-key, same-body request replays. */
    public void complete(String key, String principalName, String endpoint, int responseStatus, String responseBody) {
        jdbcTemplate.update("""
                UPDATE api_idempotency_cache
                SET response_status = ?, response_body = ?
                WHERE idempotency_key = ? AND principal_name = ? AND endpoint = ?
                """, responseStatus, responseBody, key, principalName, endpoint);
    }

    /**
     * @deprecated only used by the deprecated {@link IdempotencyResponseAdvice}, which is
     * no longer activated for any path. Rows written here carry no body_hash, so
     * {@link #claim} treats them as a mismatch (fail closed).
     */
    @Deprecated(forRemoval = true)
    public void saveIfAbsent(String key, String principalName, String endpoint, String requestHash,
                             int responseStatus, String responseBody) {
        jdbcTemplate.update("""
                INSERT INTO api_idempotency_cache (
                    idempotency_key, principal_name, endpoint, request_hash, response_status, response_body
                )
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (idempotency_key, principal_name, endpoint) DO NOTHING
                """, key, principalName, endpoint, requestHash, responseStatus, responseBody);
    }

    /** Drops an in-progress claim so the key can be retried (only when no side effect happened). */
    public void release(String key, String principalName, String endpoint) {
        jdbcTemplate.update("""
                DELETE FROM api_idempotency_cache
                WHERE idempotency_key = ? AND principal_name = ? AND endpoint = ?
                  AND response_status IS NULL
                """, key, principalName, endpoint);
    }

    /** Hourly retention purge; rows older than {@code idempotency.retention-hours} are deleted. */
    @Scheduled(fixedDelayString = "${idempotency.purge-delay-ms:3600000}", initialDelayString = "${idempotency.purge-initial-delay-ms:300000}")
    public void purgeExpired() {
        try {
            int purged = jdbcTemplate.update("""
                    DELETE FROM api_idempotency_cache
                    WHERE created_at < CURRENT_TIMESTAMP - make_interval(hours => ?)
                    """, retentionHours);
            if (purged > 0) {
                log.info("[IDEMPOTENCY] Purged {} expired idempotency rows (retention {}h)", purged, retentionHours);
            }
        } catch (Exception e) {
            log.error("[IDEMPOTENCY] Retention purge failed", e);
        }
    }

    public Optional<CachedResponse> find(String key, String principalName, String endpoint) {
        return jdbcTemplate.query("""
                SELECT response_status, response_body
                FROM api_idempotency_cache
                WHERE idempotency_key = ?
                  AND principal_name = ?
                  AND endpoint = ?
                  AND response_status IS NOT NULL
                """, (rs, rowNum) -> new CachedResponse(rs.getInt("response_status"), rs.getString("response_body")),
                key, principalName, endpoint).stream().findFirst();
    }

    public String hash(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((raw == null ? "" : raw).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private record StoredRow(String bodyHash, Integer responseStatus, String responseBody) {
    }
}
