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
 * Resolves the tenant of a TV device verification. Nothing an anonymous caller
 * types can choose the tenant:
 * <ul>
 *   <li><b>Anonymous (portal):</b> only the router that serves the SERVER-DERIVED
 *       client IP (TvClientIpResolver: remote address, X-Forwarded-For only through
 *       our trusted proxies), with the hotspot resolution rules (hotspot subnet /
 *       router address prefix, or the single active router). No match: 503
 *       {@code TV_TENANT_UNRESOLVED} (fail closed). A body {@code routerIdentity}
 *       or {@code companyId} is only a cross-check: if it contradicts the resolved
 *       router the call is 400 {@code TV_TENANT_MISMATCH}.</li>
 *   <li><b>JWT:</b> the router named by {@code routerIdentity} (or found by IP), else
 *       the principal's company (SYSADMIN: X-Company-Context, else body companyId).
 *       Non-SYSADMIN callers only in their own company (403 {@code TV_TENANT_FORBIDDEN}).</li>
 * </ul>
 * Deployment note: the IP must be the captive client's address as seen through the
 * trusted proxies. If the portal calls the API from a server (e.g. a Next.js server
 * action), that server must be counted in {@code server.trusted-proxy-count} and
 * forward the client address in X-Forwarded-For, or every anonymous verify fails closed.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TvPortalTenantResolver {

    private final HotspotSessionService hotspotSessionService;

    public record Tenant(String companyCode, String station, Long routerId, String resolvedVia) {
    }

    /**
     * @param hotspotIp the device's hotspot address from the router redirect; only checked against
     *                  a signed portal router, never used to choose one
     */
    public Tenant resolve(String serverClientIp, String hotspotIp, String routerIdentity, String declaredCompany) {
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        String declared = blankToNull(declaredCompany);
        String identity = blankToNull(routerIdentity);

        NetworkDevice device = null;
        try {
            // Anonymous callers never get to name the router; staff may.
            device = hotspotSessionService.resolveServingDeviceForPortal(principal != null ? identity : null,
                    serverClientIp, hotspotIp);
        } catch (ApiException e) {
            log.info("[TV-VERIFY] No serving router for clientIp={} (jwt={})", serverClientIp, principal != null);
        }

        if (device != null && identity != null && device.getName() != null && !identity.equalsIgnoreCase(device.getName())) {
            throw mismatch("The portal router does not match the router serving this device");
        }
        String deviceCompany = device != null ? blankToNull(device.getCompanyId()) : null;
        if (declared != null && deviceCompany != null && !declared.equalsIgnoreCase(deviceCompany)) {
            log.error("[TV-VERIFY] Tenant mismatch: declared {} but router {} belongs to {}", declared,
                    device.getName(), deviceCompany);
            throw mismatch("The captive portal company does not match the connected router");
        }

        String company;
        String via;
        if (deviceCompany != null) {
            company = deviceCompany;
            via = "network_device";
        } else if (principal != null) {
            boolean sysadmin = SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(principal.getRole());
            String selected = sysadmin ? blankToNull(TenantContext.getCompanyCode()) : null;
            company = sysadmin ? (selected != null ? selected : declared) : blankToNull(principal.getCompanyId());
            via = "jwt";
            if (company == null) {
                throw unresolved();
            }
        } else {
            // Anonymous and no router: never trust the body-declared company.
            throw unresolved();
        }

        if (principal != null && !SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(principal.getRole())) {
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

    private static TvApiException mismatch(String detail) {
        return new TvApiException(HttpStatus.BAD_REQUEST, TvErrorCodes.TENANT_MISMATCH, detail);
    }

    private static TvApiException unresolved() {
        return new TvApiException(HttpStatus.SERVICE_UNAVAILABLE, TvErrorCodes.TENANT_UNRESOLVED,
                "Could not identify the provider for this network; reconnect to the Wi-Fi and try again");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
