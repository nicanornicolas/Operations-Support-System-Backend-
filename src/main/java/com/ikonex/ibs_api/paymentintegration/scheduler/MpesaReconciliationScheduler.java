package com.ikonex.ibs_api.paymentintegration.scheduler;

import com.ikonex.ibs_api.paymentintegration.service.DarajaPullReconciliationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Slf4j
@RequiredArgsConstructor
public class MpesaReconciliationScheduler {

    /**
     * Identifier used for the PostgreSQL transaction-scoped advisory lock that gates
     * this scheduler. Picked to be unique across schedulers in the application so
     * they don't contend with each other (ExpiryScheduler uses 2026072701L, etc.).
     */
    private static final long LOCK_ID = 2026081301L;

    private final DarajaPullReconciliationService darajaReconciliationService;
    private final JdbcTemplate jdbcTemplate;

    /**
     * The transaction-scoped advisory lock ({@code pg_try_advisory_xact_lock}) is
     * automatically released on transaction commit/rollback, eliminating the leak
     * risk of session-scoped locks across pooled connections.
     */
    @Transactional
    @Scheduled(cron = "${daraja.reconciliation.cron:0 0 * * * *}")
    public void scheduledReconciliation() {
        Boolean locked;
        try {
            locked = jdbcTemplate.queryForObject(
                    "SELECT pg_try_advisory_xact_lock(?)", Boolean.class, LOCK_ID);
        } catch (Exception ex) {
            log.error("[Scheduler] Could not acquire M-Pesa reconciliation lock: {}", ex.getMessage(), ex);
            // Re-throw so the transaction rolls back cleanly and the next run can retry.
            throw ex;
        }
        if (!Boolean.TRUE.equals(locked)) {
            log.info("[Scheduler] Reconciliation lock held by another instance, skipping this run.");
            return;
        }

        log.info("[Scheduler] Starting scheduled M-Pesa reconciliation");
        try {
            // DarajaPullReconciliationService.reconcilePullTransactions() resolves the
            // reconciliation window itself -- YESTERDAY then TODAY, in East Africa Time --
            // because M-Pesa callbacks and Daraja's records settle late, so a today-only
            // window strands late-evening payments forever. Backfills for older days go
            // through MpesaPullTriggerController's targetDate.
            darajaReconciliationService.reconcilePullTransactions();
        } catch (Exception ex) {
            log.error("RECONCILIATION FAILED - AUDIT IMMEDIATELY", ex);
            // Re-throw so the transaction (and the xact lock) is rolled back cleanly.
            throw ex;
        }
    }
}
