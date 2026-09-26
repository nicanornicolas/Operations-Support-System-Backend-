package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.networkdevice.entity.VoucherIdempotencyKey;
import com.ikonex.ibs_api.networkdevice.repository.VoucherIdempotencyKeyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Optional {@code Idempotency-Key} support for the two voucher mint endpoints
 * (BACKEND_API_CONCERNS #12 "retry behavior is idempotent or returns the existing
 * generation result").
 * <p>
 * Contract:
 * <ul>
 *   <li>No header → no idempotency (legacy behavior, every POST mints).</li>
 *   <li>First use of (tenant, endpoint, key) → a claim row is inserted in the
 *       caller's transaction, the mint runs, the claim records the batch id. A
 *       failed mint rolls the claim back, so the key can be retried.</li>
 *   <li>Same key + same request body → the original batch is returned, nothing
 *       is minted and no GL is posted.</li>
 *   <li>Same key + different body → 422 {@code IDEMPOTENCY_KEY_REUSED}.</li>
 *   <li>Two concurrent requests with one key → the second blocks on the unique
 *       constraint, then gets 409 {@code IDEMPOTENCY_KEY_IN_PROGRESS}; its retry
 *       replays the first result.</li>
 * </ul>
 * Every method must run inside the caller's mint transaction.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VoucherIdempotencyService {

    public static final String ENDPOINT_HOTSPOT_CREATE = "HOTSPOT_VOUCHER_CREATE";
    public static final String ENDPOINT_FINANCE_BATCH = "FINANCE_VOUCHER_BATCH";

    public static final String IDEMPOTENCY_KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";
    public static final String IDEMPOTENCY_KEY_IN_PROGRESS = "IDEMPOTENCY_KEY_IN_PROGRESS";
    public static final String IDEMPOTENCY_KEY_INVALID = "IDEMPOTENCY_KEY_INVALID";

    static final int MAX_KEY_LENGTH = 128;

    private final VoucherIdempotencyKeyRepository repository;

    /**
     * Outcome of {@link #claim}. {@code replay == true} means the original batch in
     * {@code row} must be returned instead of minting.
     */
    public record Claim(VoucherIdempotencyKey row, boolean replay) {
    }

    /** Null/blank → empty (no idempotency requested). Otherwise trimmed and length-checked. */
    public Optional<String> normalizeKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        String key = rawKey.trim();
        if (key.length() > MAX_KEY_LENGTH) {
            throw new CodedApiException(IDEMPOTENCY_KEY_INVALID,
                    "Idempotency-Key must be at most " + MAX_KEY_LENGTH + " characters", HttpStatus.BAD_REQUEST);
        }
        return Optional.of(key);
    }

    public Claim claim(String companyId, String endpoint, String key, String requestHash) {
        Optional<VoucherIdempotencyKey> existing =
                repository.findByCompanyIdAndEndpointAndIdempotencyKey(companyId, endpoint, key);
        if (existing.isPresent()) {
            VoucherIdempotencyKey row = existing.get();
            if (!row.getRequestHash().equals(requestHash)) {
                throw new CodedApiException(IDEMPOTENCY_KEY_REUSED,
                        "This Idempotency-Key was already used with a different request body", HttpStatus.UNPROCESSABLE_ENTITY);
            }
            if (row.getSessionBatchId() == null && row.getFinanceBatchId() == null) {
                throw inProgress();
            }
            log.info("[Voucher-Idempotency] Replaying {} key for company {} → batch {}",
                    endpoint, companyId, row.getSessionBatchId());
            return new Claim(row, true);
        }
        VoucherIdempotencyKey row = VoucherIdempotencyKey.builder()
                .companyId(companyId)
                .endpoint(endpoint)
                .idempotencyKey(key)
                .requestHash(requestHash)
                .build();
        try {
            return new Claim(repository.saveAndFlush(row), false);
        } catch (DataIntegrityViolationException e) {
            // A concurrent request with the same key committed first.
            throw inProgress();
        }
    }

    public void complete(VoucherIdempotencyKey row, String sessionBatchId, UUID financeBatchId) {
        row.setSessionBatchId(sessionBatchId);
        row.setFinanceBatchId(financeBatchId);
        repository.save(row);
    }

    /** SHA-256 hex over the parts joined with a unit separator; null parts hash as empty. */
    public static String hash(Object... parts) {
        StringBuilder sb = new StringBuilder();
        for (Object part : parts) {
            sb.append(part == null ? "" : part.toString().trim()).append('\u001F');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static CodedApiException inProgress() {
        return new CodedApiException(IDEMPOTENCY_KEY_IN_PROGRESS,
                "A request with this Idempotency-Key is still being processed. Retry to receive its result.",
                HttpStatus.CONFLICT);
    }
}
