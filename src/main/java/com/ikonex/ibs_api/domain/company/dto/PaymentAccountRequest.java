package com.ikonex.ibs_api.domain.company.dto;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class PaymentAccountRequest {

    @NotNull(message = "Account type is required (PAYBILL / TILL / BANK)")
    private PaymentAccountType accountType;

    @NotBlank(message = "Short code is required")
    @Size(max = 50, message = "Short code must be at most 50 characters")
    private String shortCode;

    /** TILL-only: becomes account_reference. PAYBILL rows must leave it null (V35 CHK). */
    @Size(max = 100, message = "Till number must be at most 100 characters")
    private String tillNumber;

    /** Optional display name. No matching DB column yet, so it is accepted but not persisted. */
    private String accountName;

    @Size(max = 512, message = "Client key must be at most 512 characters")
    private String clientKey;

    @Size(max = 512, message = "Client secret must be at most 512 characters")
    private String clientSecret;

    private Boolean isDefault = false;
}