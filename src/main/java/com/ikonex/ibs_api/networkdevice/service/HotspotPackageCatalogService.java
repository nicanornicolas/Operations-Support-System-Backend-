package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.common.web.RequestIdFilter;
import com.ikonex.ibs_api.systemsetup.dto.PublicPackageResponse;
import com.ikonex.ibs_api.systemsetup.service.NetPackageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Anonymous package catalog for the captive portal (#17), shared by
 * GET /api/v1/hotspot/packages and anonymous GET /api/v1/system/packages/active.
 * <p>
 * The tenant is resolved from what the portal already sends to /hotspot/initiate
 * (routerIdentity, clientIp, companyId) via
 * {@link HotspotSessionService#resolvePortalCompanyId}. Before this change both
 * endpoints returned every tenant's packages (and TV + staff fields) to anyone.
 * <p>
 * Unresolved tenant: to keep backwards compatibility with captive-portal frontends
 * that do not yet pass routerIdentity/clientIp/companyId, the default is to serve
 * the unscoped catalog transparently (with a logged WARN and request id). Operators
 * wanting strict tenant-bound enumeration can set
 * {@code hotspot.public-packages.allow-unscoped=false}; callers without a resolvable
 * tenant then receive 400 {@code HOTSPOT_TENANT_UNRESOLVED}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotPackageCatalogService {

    public static final String HOTSPOT_TENANT_UNRESOLVED = "HOTSPOT_TENANT_UNRESOLVED";

    private final HotspotSessionService hotspotSessionService;
    private final NetPackageService netPackageService;
    /** Injected by Spring; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.systemsetup.service.PackageRouterService packageRouterService;

    @Value("${hotspot.public-packages.allow-unscoped:true}")
    private boolean allowUnscoped;

    public List<PublicPackageResponse> catalog(String routerIdentity, String clientIp, String companyId,
                                               String category, String serviceType) {
        return catalog("GET /api/v1/hotspot/packages", routerIdentity, clientIp, companyId, category, serviceType);
    }

    public List<PublicPackageResponse> catalog(String callSite, String routerIdentity, String clientIp, String companyId,
                                               String category, String serviceType) {
        Optional<String> company = hotspotSessionService.resolvePortalCompanyId(routerIdentity, clientIp, companyId);
        if (company.isEmpty()) {
            if (!allowUnscoped) {
                throw new CodedApiException(HOTSPOT_TENANT_UNRESOLVED,
                        "Could not identify the hotspot operator. Send routerIdentity (RouterOS identity), "
                                + "clientIp, or companyId.",
                        HttpStatus.BAD_REQUEST);
            }
            log.warn("[Hotspot] UNSCOPED public package catalog served at {} requestId={} (no routerIdentity/clientIp/"
                            + "companyId resolved; set hotspot.public-packages.allow-unscoped=false once the portal sends them)",
                    callSite, RequestIdFilter.currentRequestId());
        }
        List<PublicPackageResponse> packages = netPackageService.getPublicCatalog(company.orElse(null), category, serviceType);
        if (packageRouterService == null) {
            return packages;
        }
        // packages switched off for this router are left out; an unidentified router gets
        // only the packages offered on every router
        Long routerId = hotspotSessionService.resolvePortalRouterId(routerIdentity, clientIp).orElse(null);
        return packageRouterService.filterOfferedOn(packages, routerId);
    }

    /** Test seam for the emergency switch. */
    void setAllowUnscoped(boolean allowUnscoped) {
        this.allowUnscoped = allowUnscoped;
    }
}
