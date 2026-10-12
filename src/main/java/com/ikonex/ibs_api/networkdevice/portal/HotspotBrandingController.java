package com.ikonex.ibs_api.networkdevice.portal;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.domain.company.service.TenantBranding;
import com.ikonex.ibs_api.domain.company.service.TenantBrandingService;
import com.ikonex.ibs_api.platform.identity.PlatformBrand;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

/**
 * Brand for the hotspot (and TV) buying page, which nobody signs in to. The company comes from
 * the router the customer is connected through: the portal sends the router id and its signature
 * (rid / sig, or the X-Hotspot-Router headers), checked by {@link PortalRouterFilter}.
 * <ul>
 *   <li>Valid router: that company's brand (platform = false).</li>
 *   <li>No router id: the Ikonex brand (platform = true).</li>
 *   <li>Invalid or unknown router id: refused with 404 by the filter, before this runs.</li>
 * </ul>
 * GET /api/v1/hotspot/branding?rid=...&sig=...
 */
@RestController
@RequestMapping("/api/v1/hotspot")
@RequiredArgsConstructor
@Tag(name = "Hotspot portal")
public class HotspotBrandingController {

    private final TenantBrandingService brandingService;
    private final PlatformBrand platformBrand;

    public record PortalBrandResponse(boolean platform, TenantBranding brand) {
    }

    @Operation(summary = "Brand of the company that owns the serving router (hotspot / TV portal)", security = {})
    @PublicEndpoint("GET /api/v1/hotspot/branding: captive portal, before any login")
    @GetMapping("/branding")
    public ResponseEntity<ApiResponse<PortalBrandResponse>> branding() {
        Optional<TenantBranding> brand = PortalRouterContext.current()
                .map(PortalRouterContext.Router::companyCode)
                .flatMap(brandingService::resolveByCode);
        PortalBrandResponse response = brand
                .map(b -> new PortalBrandResponse(false, b))
                .orElseGet(() -> new PortalBrandResponse(true, platformBrand.get()));
        return ResponseFactory.success("Portal brand", response);
    }
}