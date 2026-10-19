package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.MailEncryption;
import jakarta.validation.constraints.*;

/**
 * Create or update a sending setup. On update, leave smsApiKey / mailPassword
 * empty to keep the stored secret.
 *
 * @param tenantId company code; platform admins may send "PLATFORM" for the Ikonex default
 */
public record SetupRequest(
        String tenantId,
        @NotNull(message = "channel is required (SMS or EMAIL)") AlertChannel channel,
        @NotBlank(message = "provider is required") @Size(max = 30) String provider,
        @NotBlank(message = "name is required") @Size(max = 100) String name,

        @Size(max = 100) String smsUsername,
        @Size(max = 500) String smsApiKey,
        @Size(max = 11, message = "smsSenderId can be at most 11 characters") String smsSenderId,

        @Size(max = 150) String mailHost,
        @Min(1) @Max(65535) Integer mailPort,
        @Size(max = 150) String mailUsername,
        @Size(max = 500) String mailPassword,
        Boolean mailSmtpAuth,
        MailEncryption mailEncryption,
        @Email(message = "fromEmail must be a valid email") @Size(max = 150) String fromEmail,
        @Size(max = 100) String fromName,
        @Email(message = "replyTo must be a valid email") @Size(max = 150) String replyTo,

        Boolean isDefault,
        Boolean active,
        @Positive(message = "dailyLimit must be positive") Integer dailyLimit) {
}
