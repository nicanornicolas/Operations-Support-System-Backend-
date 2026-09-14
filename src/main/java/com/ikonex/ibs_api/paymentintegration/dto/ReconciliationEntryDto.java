package com.ikonex.ibs_api.paymentintegration.dto;

import com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Wire DTO for a daily M-Pesa reconciliation row. Replaces the raw entity in
 * `GET /payments/mpesa/reconciliation` so the UI gets the payer profile plus a
 * computed {@code canForceReconcile} flag that is NEVER baked into the DB.
 */
public record ReconciliationEntryDto(
        UUID id,
        String receiptNumber,
        BigDecimal amount,
        String phoneNumber,
        String customerName,
        LocalDateTime transactionDate,
        String checkoutRequestId,
        String serviceType,
        String outcome,
        String notes,
        boolean canForceReconcile
) {
    public static ReconciliationEntryDto from(MpesaReconciliationEntry entry) {
        boolean canForceReconcile = !entry.getResolved()
                && ("UNMATCHED_IN_DARAJA".equals(entry.getOutcome()) || "UNMATCHED_IN_IBS".equals(entry.getOutcome()));
        return new ReconciliationEntryDto(
                entry.getId(),
                entry.getReceiptNo(),
                entry.getAmount(),
                entry.getPhoneNumber(),
                entry.getCustomerName(),
                entry.getTransactionDate(),
                entry.getCheckoutRequestId(),
                entry.getServiceType(),
                entry.getOutcome(),
                entry.getResolutionNotes(),
                canForceReconcile
        );
    }
}