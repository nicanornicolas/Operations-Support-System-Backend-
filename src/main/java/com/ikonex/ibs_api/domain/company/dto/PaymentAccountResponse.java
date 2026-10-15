package com.ikonex.ibs_api.domain.company.dto;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import lombok.Builder;
import lombok.Getter;

import java.util.UUID;

@Getter
@Builder
public class PaymentAccountResponse {
    private final UUID id;
    private final String companyCode;
    private final PaymentAccountType accountType;
    private final String shortCode;
    private final String accountReference;
    private final Boolean isDefault;
    private final Boolean isActive;
    private final String provider;
    /** Key, secret and passkey are all stored: the account can request payments. */
    private final Boolean credentialsComplete;
    private final Boolean shared;
}