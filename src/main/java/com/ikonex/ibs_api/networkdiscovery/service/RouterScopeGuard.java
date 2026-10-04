package com.ikonex.ibs_api.networkdiscovery.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.infrastructure.service.CompanyAssignmentCascade;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Company scoping for {@code network_routers} reads and actions.
 * <ul>
 *   <li>SYSADMIN/ADMIN: the company selected in the dashboard switcher
 *       ({@link TenantContext}); every company while "All companies" is selected.</li>
 *   <li>Everyone else: their own company claim; no claim sees nothing.</li>
 * </ul>
 * Routers outside the caller's scope are reported as not found, so a
 * cross-company id never confirms the router exists.
 */
@Component
@RequiredArgsConstructor
public class RouterScopeGuard {

    private final NetworkRouterRepository networkRouterRepository;

    /** Company code the caller is limited to, or {@code null} for all companies. */
    public String scopeCompany() {
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        if (principal == null) {
            throw new ApiException("Not authenticated.", HttpStatus.FORBIDDEN);
        }
        if (CompanyAssignmentCascade.isPlatformAdmin(principal)) {
            return TenantContext.getCompanyCode();
        }
        String own = principal.getCompanyScope() != null ? principal.getCompanyScope() : principal.getCompanyId();
        if (own == null || own.isBlank()) {
            throw new ApiException("User has no company scope.", HttpStatus.FORBIDDEN);
        }
        return own;
    }

    public List<NetworkRouter> visibleRouters() {
        String company = scopeCompany();
        if (company == null) {
            return networkRouterRepository.findAll();
        }
        return networkRouterRepository.findAll().stream()
                .filter(r -> company.equalsIgnoreCase(r.getCompanyId()))
                .toList();
    }

    public NetworkRouter require(Long routerIdxno) {
        NetworkRouter router = networkRouterRepository.findById(routerIdxno)
                .orElseThrow(() -> new ApiException("Router not found", HttpStatus.NOT_FOUND));
        String company = scopeCompany();
        if (company != null && !company.equalsIgnoreCase(router.getCompanyId())) {
            throw new ApiException("Router not found", HttpStatus.NOT_FOUND);
        }
        return router;
    }
}
