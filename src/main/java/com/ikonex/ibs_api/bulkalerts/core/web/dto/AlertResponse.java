package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertStatus;
import com.ikonex.ibs_api.bulkalerts.core.domain.FrequencyUnit;
import com.ikonex.ibs_api.bulkalerts.core.domain.ScheduleType;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlert;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * @param editable false when the caller may only read it (e.g. a tenant viewing a platform template)
 */
public record AlertResponse(
        Long id,
        String alertNo,
        String tenantId,
        boolean platform,
        boolean editable,
        String alertName,
        String alertDescription,
        String alertTypeCode,
        boolean smsEnabled,
        boolean emailEnabled,
        boolean realtimeEnabled,
        Long smsSetupId,
        Long emailSetupId,
        String smsMessage,
        String emailSubject,
        String emailBody,
        String realtimeTitle,
        String realtimeMessage,
        String attachmentUrl,
        String recipientTarget,
        String extraRecipients,
        Integer daysBefore,
        ScheduleType scheduleType,
        LocalDateTime scheduledAt,
        FrequencyUnit frequencyUnit,
        Integer frequencyValue,
        LocalDate startDate,
        LocalDate endDate,
        LocalDateTime nextRunAt,
        LocalDateTime lastRunAt,
        String audienceType,
        Map<String, Object> audienceFilter,
        int maxAttempts,
        int retryIntervalMin,
        AlertStatus status,
        String approvedBy,
        LocalDateTime approvedAt,
        String createdBy,
        LocalDateTime createdAt,
        String updatedBy,
        LocalDateTime updatedAt) {

    public static AlertResponse of(BulkAlert a, boolean editable) {
        return new AlertResponse(a.getIdxno(), a.getAlertNo(), a.getTenantId(), a.isPlatform(), editable,
                a.getAlertName(), a.getAlertDescription(), a.getAlertTypeCode(),
                a.isSmsEnabled(), a.isEmailEnabled(), a.isRealtimeEnabled(), a.getSmsSetupId(), a.getEmailSetupId(),
                a.getSmsMessage(), a.getEmailSubject(), a.getEmailBody(), a.getRealtimeTitle(), a.getRealtimeMessage(),
                a.getAttachmentUrl(), a.getRecipientTarget(), a.getExtraRecipients(), a.getDaysBefore(),
                a.getScheduleType(), a.getScheduledAt(), a.getFrequencyUnit(), a.getFrequencyValue(),
                a.getStartDate(), a.getEndDate(), a.getNextRunAt(), a.getLastRunAt(),
                a.getAudienceType(), a.getAudienceFilter(), a.getMaxAttempts(), a.getRetryIntervalMin(),
                a.getStatus(), a.getApprovedBy(), a.getApprovedAt(), a.getCreatedBy(), a.getCreatedAt(),
                a.getUpdatedBy(), a.getUpdatedAt());
    }
}
