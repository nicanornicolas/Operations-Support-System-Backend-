package com.ikonex.ibs_api.security;

import java.util.Set;

/**
 * Canonical role identities (D-RB1).
 *
 * <p>{@code role_key} is the authoritative stored identity. It layers 1:1 over the
 * immutable six stored codes ({@code SYSADMIN, 01..05}) while production stabilises;
 * {@code CUSTOMER_SERVICE} and {@code FINANCE_OFFICER} are defined here but have no
 * stored code yet, so they are not assignable until a later migration expands the
 * CHECK vocabulary.
 *
 * <p>Prefer these constants over raw role strings in {@code @PreAuthorize} and service
 * code. The legacy constants in {@link SecurityUtils} remain for the transition.
 */
public final class Roles {

    private Roles() {}

    // ---- Canonical role_key identities -------------------------------------

    public static final String SYSADMIN = "SYSADMIN";
    public static final String COMPANY_ADMIN = "COMPANY_ADMIN";
    public static final String MANAGEMENT = "MANAGEMENT";
    public static final String FINANCE_MANAGER = "FINANCE_MANAGER";
    public static final String CUSTOMER_SERVICE = "CUSTOMER_SERVICE";
    public static final String FINANCE_OFFICER = "FINANCE_OFFICER";
    public static final String INVESTOR = "INVESTOR";
    public static final String CUSTOMER = "CUSTOMER";

    // ---- Legacy stored codes (immutable compatibility vocabulary) ----------

    public static final String CODE_SYSADMIN = "SYSADMIN";
    public static final String CODE_COMPANY_ADMIN = "01";
    public static final String CODE_MANAGEMENT = "02";
    public static final String CODE_FINANCE_MANAGER = "03";
    public static final String CODE_INVESTOR = "04";
    public static final String CODE_CUSTOMER = "05";

    /** Every canonical role_key that is defined, including role_key-only placeholders. */
    public static final Set<String> ALL = Set.of(
            SYSADMIN, COMPANY_ADMIN, MANAGEMENT, FINANCE_MANAGER,
            CUSTOMER_SERVICE, FINANCE_OFFICER, INVESTOR, CUSTOMER);

    /** role_keys that currently have a stored legacy code and are therefore assignable. */
    public static final Set<String> CODE_BACKED = Set.of(
            SYSADMIN, COMPANY_ADMIN, MANAGEMENT, FINANCE_MANAGER, INVESTOR, CUSTOMER);

    /** role_keys defined but with no stored code yet (not assignable). */
    public static final Set<String> CODE_LESS = Set.of(CUSTOMER_SERVICE, FINANCE_OFFICER);
}
