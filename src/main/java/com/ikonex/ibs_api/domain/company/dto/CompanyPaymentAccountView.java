package com.ikonex.ibs_api.domain.company.dto;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Value;

@Value
@Builder
@AllArgsConstructor
public class CompanyPaymentAccountView {
    private final PaymentAccountType accountType;
    private final String shortCode;
    private final String accountReference;
    private final Boolean isDefault;
    private final Boolean isActive;
    private final String provider;
    private final String maskedConsumerKey;
    private final CompanyResponse companyBranding;
    private final java.util.UUID id;
    /** Key, secret and passkey are all stored: the account can request payments. */
    private final Boolean credentialsComplete;
    private final String pullRegistrationStatus;
    /** When Safaricom last answered a registration or a check, and what went wrong if it failed. */
    private final java.time.LocalDateTime pullRegisteredAt;
    private final String pullRegistrationError;
    private final String pullNominatedNumber;
    private final Boolean shared;
    /** The other companies using this short code, by name; empty when it is the company's alone. */
    private final java.util.List<String> sharedWith;
}
