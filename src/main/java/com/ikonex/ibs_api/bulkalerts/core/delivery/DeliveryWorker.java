package com.ikonex.ibs_api.bulkalerts.core.delivery;

import com.ikonex.ibs_api.bulkalerts.core.config.BulkAlertProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Drains the queue. Each poll atomically claims due messages with
 * FOR UPDATE SKIP LOCKED, so several app instances can run the worker without
 * ever sending the same message twice. A claim is a short lease: if the app
 * dies mid-send, the message becomes claimable again after the lease expires.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeliveryWorker {

    private static final String CLAIM_SQL = """
            UPDATE bulk_alert_logs
               SET status = 'SENDING', locked_until = ?, attempts = attempts + 1, updated_at = ?
             WHERE idxno IN (
                   SELECT idxno FROM bulk_alert_logs
                    WHERE (status = 'PENDING' AND next_attempt_at <= ?)
                       OR (status = 'SENDING' AND locked_until < ?)
                    ORDER BY next_attempt_at
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED)
            RETURNING idxno
            """;

    private final JdbcTemplate jdbc;
    private final DeliveryProcessor processor;
    private final BulkAlertProperties properties;

    @Scheduled(fixedDelayString = "${bulkalerts.worker.poll-interval-ms:5000}",
            initialDelayString = "${bulkalerts.worker.initial-delay-ms:20000}")
    public void poll() {
        BulkAlertProperties.Worker config = properties.getWorker();
        if (!config.isEnabled()) {
            return;
        }
        List<Long> claimed;
        try {
            claimed = claim(config.getBatchSize(), config.getLockMinutes());
        } catch (Exception e) {
            log.error("[BulkAlerts] Could not claim messages from the queue", e);
            return;
        }
        for (Long id : claimed) {
            processor.process(id);
        }
        if (!claimed.isEmpty()) {
            log.debug("[BulkAlerts] Processed {} queued message(s).", claimed.size());
        }
    }

    private List<Long> claim(int batchSize, int lockMinutes) {
        LocalDateTime now = LocalDateTime.now();
        Timestamp nowTs = Timestamp.valueOf(now);
        return jdbc.queryForList(CLAIM_SQL, Long.class,
                Timestamp.valueOf(now.plusMinutes(lockMinutes)), nowTs, nowTs, nowTs, batchSize);
    }
}
