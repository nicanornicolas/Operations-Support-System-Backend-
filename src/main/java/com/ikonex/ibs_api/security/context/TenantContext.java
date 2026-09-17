package com.ikonex.ibs_api.security.context;

/**
 * Request-scoped selected company code for SYSADMIN tenant-context switching.
 * <p>
 * Set only by {@code CompanyContextFilter} inside the request thread and cleared
 * in a {@code finally} block. Scheduled/async threads never see a value, which
 * keeps every non-request path fail-closed (RLS falls back to the JWT scope).
 * </p>
 */
public final class TenantContext {

    private static final ThreadLocal<String> COMPANY_CODE = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void setCompanyCode(String code) {
        COMPANY_CODE.set(code);
    }

    public static String getCompanyCode() {
        return COMPANY_CODE.get();
    }

    public static void clear() {
        COMPANY_CODE.remove();
    }
}