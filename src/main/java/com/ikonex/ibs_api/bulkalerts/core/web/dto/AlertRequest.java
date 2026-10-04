package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.domain.FrequencyUnit;
import com.ikonex.ibs_api.bulkalerts.core.domain.ScheduleType;
import jakarta.validation.constraints.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * Create or update an alert (template / campaign). Saved as DRAFT; content
 * rules are enforced strictly when it is activated or sent.
 *
 * @param tenantId company code; platform admins may send "PLATFORM" for a platform default
 */
public record AlertRequest(
        String tenantId,
        @NotBlank(message = "alertName is required") @Size(max = 150) String alertName,
        String alertDescription,
        @NotBlank(message = "alertTypeCode is required") @Size(max = 50) String alertTypeCode,

        Boolean smsEnabled,
        Boolean emailEnabled,
        Boolean realtimeEnabled,
        Long smsSetupId,
        Long emailSetupId,
        @Size(max = 640, message = "smsMessage can be at most 640 characters (4 SMS parts)") String smsMessage,
        @Size(max = 255) String emailSubject,
        @Size(max = 100_000) String emailBody,
        @Size(max = 150) String realtimeTitle,
        @Size(max = 500) String realtimeMessage,
        @Size(max = 2000) String attachmentUrl,

        @Size(max = 30) String recipientTarget,
        @Size(max = 4000) String extraRecipients,
        @Min(0) @Max(60) Integer daysBefore,

        ScheduleType scheduleType,
        LocalDateTime scheduledAt,
        FrequencyUnit frequencyUnit,
        @Positive Integer frequencyValue,
        LocalDate startDate,
        LocalDate endDate,

        @Size(max = 30) String audienceType,
        Map<String, Object> audienceFilter,

        @Min(1) @Max(10) Integer maxAttempts,
        @Min(1) @Max(1440) Integer retryIntervalMin) {
}
