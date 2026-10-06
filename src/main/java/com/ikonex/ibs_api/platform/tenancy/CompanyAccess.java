package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * The one answer to "may the current work touch a record of this company?" for reads and
 * writes by id (blueprint D-11).
 * <ul>
 *   <li>SYSADMIN: any company when none is selected, else the selected company only.</li>
 *   <li>Other signed-in users: their own company only.</li>
 *   <li>No signed-in user (scheduled jobs, payment callbacks, RADIUS): the company the work
 *       is bound to; platform-scope work may read any. Unbound work may touch nothing.</li>
 * </ul>
 * A record of another company is reported as "not found", the same answer as a record that
 * does not exist, so its existence is not revealed.
 */
@Component
@RequiredArgsConstructor
public class CompanyAccess {

    private final TenantRegistry tenantRegistry;

    public boolean allows(String recordCompanyCode) {
        return allowsTenant(tenantRegistry.getId(recordCompanyCode));
    }

    public boolean allowsTenant(UUID recordTenantId) {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        if (user != null) {
            if (SecurityUtils.isPlatformAdmin(user)) {
                String selected = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
                return selected == null || selected.isBlank() || same(tenantRegistry.getId(selected), recordTenantId);
            }
            String own = user.getCompanyScope() != null && !user.getCompanyScope().isBlank()
                    ? user.getCompanyScope() : user.getCompanyId();
            return same(tenantRegistry.getId(own), recordTenantId);
        }
        Binding binding = TenantContext.current().orElse(null);
        if (binding == null) {
            return false;
        }
        return binding.scope() == Scope.PLATFORM
                || (binding.scope() == Scope.TENANT && same(binding.tenantId(), recordTenantId));
    }

    public void requireOrNotFound(String recordCompanyCode, String notFoundMessage) {
        if (!allows(recordCompanyCode)) {
            throw new ApiException(notFoundMessage, HttpStatus.NOT_FOUND);
        }
    }

    public void requireTenantOrNotFound(UUID recordTenantId, String notFoundMessage) {
        if (!allowsTenant(recordTenantId)) {
            throw new ApiException(notFoundMessage, HttpStatus.NOT_FOUND);
        }
    }

    /** An unknown or missing company never matches, not even another unknown one. */
    private static boolean same(UUID a, UUID b) {
        return a != null && a.equals(b);
    }
}
