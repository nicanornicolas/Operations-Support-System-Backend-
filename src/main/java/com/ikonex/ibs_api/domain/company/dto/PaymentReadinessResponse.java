package com.ikonex.ibs_api.domain.company.dto;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;

/**
 * Can this company take mobile-money payments right now? {@code ready} is true when it has
 * one default, active PAYBILL or TILL account whose stored credentials are complete and
 * readable. {@code problem} says what is missing otherwise. It does not call the provider:
 * use the payment-account test for that.
 */
public record PaymentReadinessResponse(String companyCode, String companyName, boolean ready, String problem,
                                       String provider, PaymentAccountType accountType, String shortCode,
                                       String pullRegistrationStatus) {
}
