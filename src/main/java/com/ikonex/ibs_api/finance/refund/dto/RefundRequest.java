package com.ikonex.ibs_api.finance.refund.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/** A refund is always raised against one payment: HOTSPOT (also TV) or PPPOE. */
public record RefundRequest(
        @NotBlank String paymentType,
        @NotNull UUID paymentId,
        @NotNull @Positive BigDecimal amount,
        @NotBlank @Size(max = 255) String reason) {
}
