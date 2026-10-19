package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

/** The wizard's Audience step: which segment, for which company. */
public record AudiencePreviewRequest(
        String tenantId,
        @NotBlank(message = "audienceType is required") @Size(max = 30) String audienceType,
        Map<String, Object> filter) {
}
