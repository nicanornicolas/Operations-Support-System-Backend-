package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record OptoutRequest(
        String tenantId,
        @NotNull(message = "channel is required (SMS or EMAIL)") AlertChannel channel,
        @NotBlank(message = "recipient is required") @Size(max = 150) String recipient,
        @Size(max = 255) String reason) {
}
