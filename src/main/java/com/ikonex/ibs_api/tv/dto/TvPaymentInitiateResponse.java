package com.ikonex.ibs_api.tv.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = """
        STK push accepted by M-Pesa. A retry with the same Idempotency-Key and the same canonical body \
        returns this same body (HTTP 201, replayed=true) and never sends a second STK push. No GL posting \
        or provisioning happens here; both run only after the committed M-Pesa confirmation.""")
public class TvPaymentInitiateResponse {

    @Schema(description = "Stable reference for status polling and support.", example = "TV-20260926101500-1A2B3C4D")
    private String transactionReference;

    private Boolean mpesaStkPushTriggered;

    @Schema(description = "Daraja CheckoutRequestID; always non-null on success (the STK rail is the only TV rail).")
    private String checkoutRequestId;

    @Schema(example = "/api/v1/tv/payments/TV-20260926101500-1A2B3C4D/status")
    private String statusUrl;

    @Schema(description = "True when this body is a replay of an earlier request with the same Idempotency-Key.")
    private Boolean replayed;

    private ValidationOutcome validationOutcome;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ValidationOutcome {
        private Boolean valid;
        @DecimalString
        @Schema(type = "string", description = "Amount charged, decimal string scale 2.", example = "1500.00")
        private BigDecimal serverAmount;
        @Schema(example = "KES")
        private String currency;
        private String message;
    }
}
