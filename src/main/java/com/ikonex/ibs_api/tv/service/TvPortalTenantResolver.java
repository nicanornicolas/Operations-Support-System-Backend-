package com.ikonex.ibs_api.tv.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.tv.exception.TvApiException;
import com.ikonex.ibs_api.tv.exception.TvErrorCodes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Resolves the tenant a TV device verification belongs to, with the hotspot
 * portal's order of authority (HotspotSessionService#initiatePayment):
 * <ol>
 *   <li>{@code network_device.company_id} of the router serving the portal
 *       (routerIdentity, else unique client-IP subnet match, else the only router);</li>
 *   <li>the caller's JWT (SYSADMIN: selected X-Company-Context, else own company);</li>
 *   <li>the portal-declared {@code companyId};</li>
 *   <li>otherwise fail closed with 503 {@code TV_TENANT_UNRESOLVED}.</li>
 * </ol>
 * A declared company that contradicts the serving router is rejected (400
 * {@code TV_TENANT_MISMATCH}); a non-SYSADMIN JWT caller can only verify inside
 * its own company (403 {@code TV_TENANT_FORBIDDEN}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TvPortalTenantResolver {

    private final HotspotSessionService hotspotSessionService;

    public record Tenant(String companyCode, String station, Long routerId, String resolvedVia) {
    }

    public Tenant resolve(String routerIdentity, String clientIp, String declaredCompany) {
        NetworkDevice device = null;
        try {
            device = hotspotSessionService.resolveServingDeviceForPortal(routerIdentity, clientIp);
        } catch (ApiException e) {
            log.info("[TV-VERIFY] Serving router not identified (routerIdentity={}, clientIp={}); trying JWT/declared tenant",
                    routerIdentity, clientIp);
        }
        String deviceCompany = device != null ? blankToNull(device.getCompanyId()) : null;
        String declared = blankToNull(declaredCompany);

        UserPrincipal principal = SecurityUtils.getCurrentUser();
        boolean sysadmin = principal != null && SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(principal.getRole());
        String jwtCompany = null;
        if (principal != null) {
            jwtCompany = sysadmin && blankToNull(TenantContext.getCompanyCode()) != null
                    ? TenantContext.getCompanyCode().trim()
                    : blankToNull(principal.getCompanyId());
        }

        if (declared != null && deviceCompany != null && !declared.equalsIgnoreCase(deviceCompany)) {
            log.error("[TV-VERIFY] Tenant mismatch: portal declared {} but router {} belongs to {}",
                    declared, device.getName(), deviceCompany);
            throw new TvApiException(HttpStatus.BAD_REQUEST, TvErrorCodes.TENANT_MISMATCH,
                    "The captive portal company does not match the connected router");
        }

        String company;
        String via;
        if (deviceCompany != null) {
            company = deviceCompany;
            via = "network_device";
        } else if (jwtCompany != null) {
            company = jwtCompany;
            via = "jwt";
        } else if (declared != null) {
            company = declared;
            via = "portal_declared";
        } else {
            throw new TvApiException(HttpStatus.SERVICE_UNAVAILABLE, TvErrorCodes.TENANT_UNRESOLVED,
                    "Could not identify the provider for this network; reconnect to the Wi-Fi and try again");
        }

        if (principal != null && !sysadmin) {
            String own = blankToNull(principal.getCompanyId());
            if (own == null || !own.equalsIgnoreCase(company)) {
                throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.TENANT_FORBIDDEN,
                        "Not allowed to act in another company");
            }
        }

        String station = device != null ? blankToNull(device.getStationId()) : null;
        if (station == null && principal != null) {
            station = blankToNull(principal.getStationId());
        }
        return new Tenant(company, station, device != null ? device.getId() : null, via);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
