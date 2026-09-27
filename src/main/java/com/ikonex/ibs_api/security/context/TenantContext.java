package com.ikonex.ibs_api.security.context;

import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;

/**
 * Legacy company-code API over the single tenant binding
 * ({@link com.ikonex.ibs_api.platform.tenancy.TenantContext}). Holds no state.
 * <p>
 * Set only by {@code CompanyContextFilter} inside the request thread and cleared
 * in a {@code finally} block. Scheduled/async threads never see a value, which
 * keeps every non-request path fail-closed (RLS falls back to the JWT scope).
 * </p>
 *
 * @deprecated transition facade (blueprint 13.8); use
 * {@link com.ikonex.ibs_api.platform.tenancy.TenantContext}. Removed in R4.
 */
@Deprecated
public final class TenantContext {

    private TenantContext() {
    }

    public static void setCompanyCode(String code) {
        if (code == null) {
            clear();
            return;
        }
        com.ikonex.ibs_api.platform.tenancy.TenantContext.bind(
                Binding.forLegacyCompanyCode(TenantRegistry.lookupId(code), code));
    }

    public static String getCompanyCode() {
        return com.ikonex.ibs_api.platform.tenancy.TenantContext.current()
                .map(Binding::legacyCompanyCode)
                .orElse(null);
    }

    public static void clear() {
        com.ikonex.ibs_api.platform.tenancy.TenantContext.clear();
    }
}
