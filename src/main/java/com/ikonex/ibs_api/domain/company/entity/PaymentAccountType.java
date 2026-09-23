package com.ikonex.ibs_api.domain.company.entity;

/**
 * The merchant account type used to construct a Daraja payment request.
 *
 * <p>Keep this enum synchronized with the payment_accounts database CHECK
 * constraint introduced by V35.</p>
 */
public enum PaymentAccountType {
    PAYBILL,
    TILL,
    BANK
}
