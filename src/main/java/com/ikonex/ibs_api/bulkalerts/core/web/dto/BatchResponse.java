package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.domain.BatchStatus;
import com.ikonex.ibs_api.bulkalerts.core.domain.TriggerSource;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertBatch;

import java.time.LocalDateTime;

/** Progress of one send run; the Send step polls this. */
public record BatchResponse(
        Long id,
        String batchNo,
        String tenantId,
        Long alertId,
        TriggerSource triggerSource,
        BatchStatus status,
        int totalRecipients,
        int sentCount,
        int failedCount,
        int skippedCount,
        int pendingCount,
        int progressPercent,
        LocalDateTime startedAt,
        LocalDateTime completedAt,
        String createdBy,
        LocalDateTime createdAt) {

    public static BatchResponse of(BulkAlertBatch b) {
        int done = b.getSentCount() + b.getFailedCount() + b.getSkippedCount();
        int pending = Math.max(0, b.getTotalRecipients() - done);
        int percent = b.getTotalRecipients() == 0 ? 100 : Math.min(100, done * 100 / b.getTotalRecipients());
        return new BatchResponse(b.getIdxno(), b.getBatchNo(), b.getTenantId(), b.getAlertId(), b.getTriggerSource(),
                b.getStatus(), b.getTotalRecipients(), b.getSentCount(), b.getFailedCount(), b.getSkippedCount(),
                pending, percent, b.getStartedAt(), b.getCompletedAt(), b.getCreatedBy(), b.getCreatedAt());
    }
}
