package com.ikonex.ibs_api.paymentintegration.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

@Service
@Slf4j
public class DarajaPullReconciliationService {

    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final DarajaReconciliationService darajaReconciliationService;
    private final Clock clock;

    public DarajaPullReconciliationService(DarajaReconciliationService darajaReconciliationService) {
        this(darajaReconciliationService, Clock.system(EAT_ZONE));
    }

    /** Test seam: a fixed clock makes the "which calendar day" assertion deterministic. */
    DarajaPullReconciliationService(DarajaReconciliationService darajaReconciliationService, Clock clock) {
        this.darajaReconciliationService = darajaReconciliationService;
        this.clock = clock;
    }

    /**
     * Reconciles TODAY in East Africa Time, not the JVM default zone. The cron runs
     * hourly, so a "yesterday" window would miss today's lost webhooks -- which is
     * exactly what the sweep exists to heal. Past days are reachable on demand via
     * MpesaPullTriggerController's targetDate parameter; use that as the backfill path
     * rather than widening the automated window.
     */
    public void reconcilePullTransactions() {
        log.info("[Daraja] Starting pull reconciliation");
        try {
            // withZone, not the clock's own zone: the business day is Nairobi's calendar
            // day, so the zone is pinned here rather than inherited from the JVM default.
            LocalDate today = LocalDate.now(clock.withZone(EAT_ZONE));
            var summary = darajaReconciliationService.reconcileWindow(today);
            log.info("[Daraja] Pull reconciliation completed: {}", summary);
        } catch (Exception e) {
            log.error("[Daraja] Pull reconciliation failed: {}", e.getMessage());
            throw e;
        }
    }

    public void reconcileSpecificTransaction(String transactionId) {
        log.info("[Daraja] Reconciling transaction: {}", transactionId);
        try {
            var response = darajaReconciliationService.queryTransactionStatus(transactionId, null);
            log.info("[Daraja] Transaction reconciliation completed: {}", response);
        } catch (Exception e) {
            log.error("[Daraja] Transaction reconciliation failed for {}: {}", transactionId, e.getMessage());
            throw e;
        }
    }
}
