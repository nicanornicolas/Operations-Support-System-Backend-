package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.MailEncryption;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;

import java.time.LocalDateTime;

/** A setup as returned by the API. Secrets are never included, only whether they are set. */
public record SetupResponse(
        Long id,
        String tenantId,
        boolean platform,
        AlertChannel channel,
        String provider,
        String name,
        String smsUsername,
        boolean smsApiKeySet,
        String smsSenderId,
        String mailHost,
        Integer mailPort,
        String mailUsername,
        boolean mailPasswordSet,
        boolean mailSmtpAuth,
        MailEncryption mailEncryption,
        String fromEmail,
        String fromName,
        String replyTo,
        boolean isDefault,
        boolean active,
        Integer dailyLimit,
        LocalDateTime lastTestAt,
        String lastTestStatus,
        String lastTestMessage,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static SetupResponse of(BulkAlertSetup s) {
        return new SetupResponse(s.getIdxno(), s.getTenantId(), s.isPlatform(), s.getChannel(), s.getProvider(),
                s.getName(), s.getSmsUsername(), hasText(s.getSmsApiKey()), s.getSmsSenderId(),
                s.getMailHost(), s.getMailPort(), s.getMailUsername(), hasText(s.getMailPassword()),
                s.isMailSmtpAuth(), s.getMailEncryption(), s.getFromEmail(), s.getFromName(), s.getReplyTo(),
                s.isDefaultSetup(), s.isActive(), s.getDailyLimit(), s.getLastTestAt(), s.getLastTestStatus(),
                s.getLastTestMessage(), s.getCreatedBy(), s.getCreatedAt(), s.getUpdatedAt());
    }

    private static boolean hasText(String value) {
        return value != null && !value.isEmpty();
    }
}
