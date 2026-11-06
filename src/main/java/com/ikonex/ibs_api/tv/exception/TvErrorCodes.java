package com.ikonex.ibs_api.tv.exception;

/** Stable error codes returned in {@code message} (and {@code data.code}) by the TV endpoints. */
public final class TvErrorCodes {

    private TvErrorCodes() {
    }

    // Auth / tenancy
    public static final String AUTHENTICATION_REQUIRED = "TV_AUTHENTICATION_REQUIRED";
    public static final String PORTAL_TOKEN_INVALID = "TV_PORTAL_TOKEN_INVALID";
    public static final String PORTAL_TOKEN_EXPIRED = "TV_PORTAL_TOKEN_EXPIRED";
    public static final String PORTAL_TOKEN_MISMATCH = "TV_PORTAL_TOKEN_MISMATCH";

    // Vouchers
    public static final String VOUCHER_NOT_FOUND = "TV_VOUCHER_NOT_FOUND";
    public static final String VOUCHER_NOT_TV = "TV_VOUCHER_NOT_TV";
    public static final String VOUCHER_VOID = "TV_VOUCHER_VOID";
    public static final String VOUCHER_USED = "TV_VOUCHER_USED";
    public static final String VOUCHER_WRONG_SITE = "TV_VOUCHER_WRONG_SITE";
    public static final String PORTAL_TOKEN_NOT_CONFIGURED = "TV_PORTAL_TOKEN_NOT_CONFIGURED";
    public static final String TENANT_FORBIDDEN = "TV_TENANT_FORBIDDEN";
    public static final String TENANT_UNRESOLVED = "TV_TENANT_UNRESOLVED";
    public static final String TENANT_MISMATCH = "TV_TENANT_MISMATCH";
    /** The router or company is suspended for unpaid system fees; no new purchase. */
    public static final String SALES_PAUSED = "TV_SALES_PAUSED";
    /** The system has lost all contact with the router: a purchase would never connect. */
    public static final String ROUTER_UNREACHABLE = "TV_ROUTER_UNREACHABLE";

    // Input
    public static final String INVALID_PHONE = "TV_INVALID_PHONE";
    public static final String INVALID_MAC = "TV_INVALID_MAC";
    public static final String DEVICE_TOKEN_INVALID = "TV_DEVICE_TOKEN_INVALID";
    public static final String CUSTOMER_PHONE_OTHER_TENANT = "TV_CUSTOMER_PHONE_OTHER_TENANT";

    // Package / price
    public static final String PACKAGE_NOT_FOUND = "TV_PACKAGE_NOT_FOUND";
    public static final String PACKAGE_NOT_TV = "TV_PACKAGE_NOT_TV";
    public static final String PACKAGE_UNAVAILABLE = "TV_PACKAGE_UNAVAILABLE";
    public static final String PACKAGE_PRICE_INVALID = "TV_PACKAGE_PRICE_INVALID";
    public static final String AMOUNT_MISMATCH = "AMOUNT_MISMATCH";

    // Idempotency
    public static final String IDEMPOTENCY_KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";
    public static final String IDEMPOTENCY_REQUEST_IN_PROGRESS = "IDEMPOTENCY_REQUEST_IN_PROGRESS";

    // Payment
    public static final String STK_NOT_ACCEPTED = "TV_STK_NOT_ACCEPTED";
    public static final String STK_OUTCOME_UNKNOWN = "TV_STK_OUTCOME_UNKNOWN";
    public static final String PAYMENT_ALREADY_PENDING = "TV_PAYMENT_ALREADY_PENDING";
    public static final String RATE_LIMITED = "TV_RATE_LIMITED";
    public static final String OWNER_MISMATCH = "TV_OWNER_MISMATCH";
    public static final String TRANSACTION_NOT_FOUND = "TV_TRANSACTION_NOT_FOUND";
}
