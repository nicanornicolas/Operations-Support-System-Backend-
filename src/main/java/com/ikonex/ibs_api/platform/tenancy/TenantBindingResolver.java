package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.security.Roles;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.RoleKeys;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Turns the authenticated caller into the one tenant binding of the request (tenancy R2).
 * <ul>
 *   <li>SYSADMIN with a company selected: that company. An unknown company keeps its code
 *       and no id, so it fails closed instead of meaning "all companies".</li>
 *   <li>SYSADMIN without a selection: platform scope, no company.</li>
 *   <li>Investor: investor scope, pinned to their investor id, no company.</li>
 *   <li>Everyone else: their own company. An account without a company gets a binding
 *       with no company, which sees nothing.</li>
 * </ul>
 * {@code legacyCompanyCode} is filled only for the SYSADMIN selection: the legacy
 * {@code security.context.TenantContext} facade reads it as "the selected company".
 */
@Component
@RequiredArgsConstructor
public class TenantBindingResolver {

    private final TenantRegistry tenantRegistry;

    public Binding resolve(UserPrincipal caller, String selectedCompany) {
        if (caller == null) {
            return null;
        }
        String actor = caller.getUsername();
        if (SecurityUtils.isPlatformAdmin(caller)) {
            if (hasText(selectedCompany) && !"ALL".equalsIgnoreCase(selectedCompany.trim())) {
                String code = selectedCompany.trim();
                return new Binding(tenantRegistry.getId(code), Scope.TENANT, actor, null, code);
            }
            return new Binding(null, Scope.PLATFORM, actor, null, null);
        }
        if (Roles.INVESTOR.equals(RoleKeys.resolve(caller.getRole()).orElse(""))) {
            return new Binding(null, Scope.INVESTOR, actor, caller.getInvestorScope(), null);
        }
        String company = hasText(caller.getCompanyScope()) ? caller.getCompanyScope() : caller.getCompanyId();
        return new Binding(tenantRegistry.getId(company), Scope.TENANT, actor, null, null);
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
