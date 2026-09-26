package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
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
 * When nothing resolves the answer is 400 {@code HOTSPOT_TENANT_UNRESOLVED}, unless
 * {@code hotspot.public-packages.allow-unscoped=true} (emergency switch, logs a
 * warning, restores the old all-tenant list with the slim DTO).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotPackageCatalogService {

    public static final String HOTSPOT_TENANT_UNRESOLVED = "HOTSPOT_TENANT_UNRESOLVED";

    private final HotspotSessionService hotspotSessionService;
    private final NetPackageService netPackageService;

    @Value("${hotspot.public-packages.allow-unscoped:false}")
    private boolean allowUnscoped;

    public List<PublicPackageResponse> catalog(String routerIdentity, String clientIp, String companyId,
                                               String category, String serviceType) {
        Optional<String> company = hotspotSessionService.resolvePortalCompanyId(routerIdentity, clientIp, companyId);
        if (company.isEmpty()) {
            if (!allowUnscoped) {
                throw new CodedApiException(HOTSPOT_TENANT_UNRESOLVED,
                        "Could not identify the hotspot operator. Send routerIdentity (RouterOS identity), "
                                + "clientIp, or companyId.",
                        HttpStatus.BAD_REQUEST);
            }
            log.warn("[Hotspot] Public package catalog served UNSCOPED (hotspot.public-packages.allow-unscoped=true)"
                    + " routerIdentity={} clientIp={}", routerIdentity, clientIp);
        }
        return netPackageService.getPublicCatalog(company.orElse(null), category, serviceType);
    }

    /** Test seam for the emergency switch. */
    void setAllowUnscoped(boolean allowUnscoped) {
        this.allowUnscoped = allowUnscoped;
    }
}
