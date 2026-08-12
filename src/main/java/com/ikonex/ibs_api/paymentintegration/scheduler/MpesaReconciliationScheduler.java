package com.ikonex.ibs_api.paymentintegration.scheduler;

import com.ikonex.ibs_api.paymentintegration.service.DarajaPullReconciliationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class MpesaReconciliationScheduler {

    private final DarajaPullReconciliationService reconciliationService;

    @Scheduled(cron = "${daraja.reconciliation.cron:0 0 * * * *}")
    public void scheduledReconciliation() {
        log.info("[Scheduler] Starting scheduled M-Pesa reconciliation");
        try {
            reconciliationService.reconcilePullTransactions();
        } catch (Exception e) {
            log.error("[Scheduler] Scheduled reconciliation failed: {}", e.getMessage());
        }
    }
}

