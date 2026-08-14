package com.ikonex.ibs_api.paymentintegration.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

@Service
@Slf4j
@RequiredArgsConstructor
public class DarajaPullReconciliationService {

    private final DarajaReconciliationService darajaReconciliationService;

    public void reconcilePullTransactions() {
        log.info("[Daraja] Starting pull reconciliation");
        try {
            LocalDate today = LocalDate.now();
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
