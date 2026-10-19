package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fire a trigger through the API (e.g. OTP from another service, or testing).
 * Recipients are supplied explicitly here; built-in triggers read them from
 * the source records instead.
 *
 * @param sensitiveKeys variables masked in stored logs, e.g. ["otp"]
 */
public record TriggerRequest(
        @NotBlank(message = "typeCode is required") String typeCode,
        String tenantId,
        @NotEmpty(message = "at least one recipient is required") @Size(max = 100) List<@Valid RecipientDto> recipients,
        Map<String, String> variables,
        Set<String> sensitiveKeys,
        Integer daysBefore,
        @Size(max = 50) String referenceType,
        @Size(max = 100) String referenceId,
        @Size(max = 120) String idempotencyKey) {

    /** @param target recipient target code; defaults to CUSTOMER */
    public record RecipientDto(
            @Size(max = 30) String target,
            @Size(max = 150) String name,
            @Size(max = 30) String phone,
            @Size(max = 150) String email,
            @Size(max = 100) String userRef,
            Map<String, String> variables) {
    }
}
