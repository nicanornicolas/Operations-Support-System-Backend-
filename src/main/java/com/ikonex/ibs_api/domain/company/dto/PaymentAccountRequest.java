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

    /** M-Pesa online (STK push) passkey. Required for PAYBILL and TILL: without it no payment can be requested. */
    @Size(max = 512, message = "Passkey must be at most 512 characters")
    private String passkey;

    /** Mobile-money provider. Only MPESA is integrated today; omitted = MPESA. */
    @Size(max = 30, message = "Provider must be at most 30 characters")
    private String provider;

    /**
     * Optional. A Safaricom line of the organisation that owns the paybill / till. With it
     * the account is registered for Safaricom's transaction statement (Pull) as soon as it
     * is added; without it that registration waits until the number is supplied.
     */
    @Size(max = 20, message = "Nominated number must be at most 20 characters")
    private String nominatedNumber;

    private Boolean isDefault = false;

    /**
     * This paybill or till is used by other companies too (system administrator only). The
     * accounts already holding it are marked shared as well; credentials left blank are taken
     * from the account already saved for it.
     */
    private Boolean shared = false;
}