package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * One-step bulk send: the message and the recipients in one request, nothing to
 * create first. Channels follow the content you fill in:
 * smsMessage -> SMS, emailSubject + emailBody -> email, realtimeMessage -> in-app.
 * <p>
 * Recipients: emails and/or phones, or an audienceType (+ filter) such as ACTIVE,
 * EXPIRED, EXPIRING_IN_DAYS {"days": 3}, BY_STATION {"stationId": "..."}.
 * Placeholders such as {{tenantName}} and {{recipientName}} work as in templates.
 *
 * @param tenantId company the message is sent as (its setup, or the Ikonex default)
 */
public record BulkSendRequest(
        String tenantId,
        @Size(max = 640, message = "smsMessage can be at most 640 characters (4 SMS parts)") String smsMessage,
        @Size(max = 255) String emailSubject,
        @Size(max = 100_000) String emailBody,
        @Size(max = 150) String realtimeTitle,
        @Size(max = 500) String realtimeMessage,
        Long smsSetupId,
        Long emailSetupId,
        @Size(max = 50000, message = "at most 50000 emails per send") List<String> emails,
        @Size(max = 50000, message = "at most 50000 phones per send") List<String> phones,
        @Size(max = 30) String audienceType,
        Map<String, Object> filter) {

    public boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public SendRequest recipients() {
        return new SendRequest(emails, phones, audienceType, filter);
    }
}
