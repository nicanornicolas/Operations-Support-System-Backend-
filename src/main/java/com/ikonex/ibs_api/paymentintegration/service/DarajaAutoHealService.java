package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.domain.reconciliation.service.CommercialReconciliationEngine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Runs a single Daraja Pull auto-heal in its own transaction (REQUIRES_NEW) so
 * one failing heal can never mark the reconciliation sweep's shared transaction
 * rollback-only and abort the whole day.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DarajaAutoHealService {

    private final CommercialReconciliationEngine commercialReconciliationEngine;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void heal(String checkoutRequestId, String receiptNumber, BigDecimal amount,
                     String phoneNumber, LocalDateTime transactionDate, String rawPayload) {
        commercialReconciliationEngine.reconcileMpesaCallback(
                checkoutRequestId,
                0,
                "Settled via Daraja Pull API",
                receiptNumber,
                amount,
                phoneNumber,
                transactionDate,
                rawPayload);
    }
}