package com.ikonex.ibs_api.tv.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class TvPaymentInitiateResponse {
    private String transactionReference;
    private Boolean mpesaStkPushTriggered;
    private String checkoutRequestId;
    private String statusUrl;
    private ValidationOutcome validationOutcome;

    @Data
    @Builder
    public static class ValidationOutcome {
        private Boolean valid;
        private BigDecimal serverAmount;
        private String message;
    }
}
