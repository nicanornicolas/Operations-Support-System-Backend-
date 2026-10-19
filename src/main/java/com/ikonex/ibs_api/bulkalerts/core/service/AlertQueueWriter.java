package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertLog;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertLogRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * Persists composed rows. Each write runs in its own transaction, so a
 * duplicate (same idempotency key + channel) is dropped quietly without
 * rolling back anything else, including the caller's transaction.
 */
@Slf4j
@Component
public class AlertQueueWriter {

    private final BulkAlertLogRepository logs;
    private final TransactionTemplate newTransaction;

    public AlertQueueWriter(BulkAlertLogRepository logs, PlatformTransactionManager txManager) {
        this.logs = logs;
        this.newTransaction = new TransactionTemplate(txManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Counts of what happened to a set of rows. */
    public record Outcome(int queued, int skipped, int duplicates) {
        public static final Outcome NONE = new Outcome(0, 0, 0);

        public Outcome plus(Outcome other) {
            return new Outcome(queued + other.queued, skipped + other.skipped, duplicates + other.duplicates);
        }

        public int total() {
            return queued + skipped + duplicates;
        }
    }

    /** Writes rows one by one (event path, small volumes). */
    public Outcome write(List<BulkAlertLog> rows) {
        Outcome outcome = Outcome.NONE;
        for (BulkAlertLog row : rows) {
            outcome = outcome.plus(writeOne(row));
        }
        return outcome;
    }

    /**
     * Writes a chunk in one transaction (campaign path). The caller has already
     * removed in-batch duplicates; if an unexpected duplicate still appears the
     * chunk falls back to row-by-row writes.
     */
    public Outcome writeChunk(List<BulkAlertLog> rows) {
        if (rows.isEmpty()) {
            return Outcome.NONE;
        }
        try {
            newTransaction.executeWithoutResult(status -> logs.saveAll(rows));
            int skipped = (int) rows.stream().filter(r -> r.getStatus() == DeliveryStatus.SKIPPED).count();
            return new Outcome(rows.size() - skipped, skipped, 0);
        } catch (DataIntegrityViolationException e) {
            log.warn("[BulkAlerts] Chunk of {} hit a duplicate; retrying row by row.", rows.size());
            rows.forEach(r -> r.setIdxno(null));
            return write(rows);
        }
    }

    private Outcome writeOne(BulkAlertLog row) {
        if (row.getIdempotencyKey() != null
                && logs.existsByIdempotencyKeyAndChannel(row.getIdempotencyKey(), row.getChannel())) {
            return new Outcome(0, 0, 1);
        }
        try {
            newTransaction.executeWithoutResult(status -> logs.save(row));
        } catch (DataIntegrityViolationException e) {
            // Lost a race with another instance writing the same key: already queued, nothing to do.
            log.debug("[BulkAlerts] Duplicate suppressed for key {}", row.getIdempotencyKey());
            return new Outcome(0, 0, 1);
        }
        return row.getStatus() == DeliveryStatus.SKIPPED ? new Outcome(0, 1, 0) : new Outcome(1, 0, 0);
    }
}
