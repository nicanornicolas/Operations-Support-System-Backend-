package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertLog;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** One delivery record. The message shown is the stored copy, with secrets (OTP) masked. */
public record LogResponse(
        Long id,
        String tenantId,
        Long alertId,
        Long batchId,
        String alertTypeCode,
        AlertChannel channel,
        String recipient,
        String recipientName,
        String subject,
        String message,
        DeliveryStatus status,
        int attempts,
        int maxAttempts,
        LocalDateTime nextAttemptAt,
        String provider,
        String providerMessageId,
        String errorMessage,
        BigDecimal cost,
        String referenceType,
        String referenceId,
        LocalDateTime sentAt,
        LocalDateTime createdAt) {

    public static LogResponse of(BulkAlertLog l) {
        return new LogResponse(l.getIdxno(), l.getTenantId(), l.getAlertId(), l.getBatchId(), l.getAlertTypeCode(),
                l.getChannel(), l.getRecipient(), l.getRecipientName(), l.getSubject(), l.getMessage(), l.getStatus(),
                l.getAttempts(), l.getMaxAttempts(), l.getNextAttemptAt(), l.getProvider(), l.getProviderMessageId(),
                l.getErrorMessage(), l.getCost(), l.getReferenceType(), l.getReferenceId(), l.getSentAt(), l.getCreatedAt());
    }
}
