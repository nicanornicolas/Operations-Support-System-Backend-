package com.ikonex.ibs_api.domain.company.controller;

import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.domain.company.service.TenantBranding;
import com.ikonex.ibs_api.domain.company.service.TenantBrandingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Track 2 — public tenant-brand endpoint (permitAll).
 *
 * Serves ONLY brand tokens (name, colors, logo, support contacts) so the
 * frontend can theme itself to the requesting subdomain/custom-domain. No
 * secrets, no API docs, no payment accounts. Unknown/inactive tenants return
 * 404 — never the payload.
 */
@PublicEndpoint("GET /api/v1/public/branding — sign-in page branding")
@RestController
@RequestMapping("/api/v1/public")
@RequiredArgsConstructor
@Tag(name = "Public Tenant Branding", description = "Public brand tokens for subdomain-based theming")
public class PublicBrandingController {

    private final TenantBrandingService tenantBrandingService;

    @Operation(summary = "Resolve tenant brand tokens from Host (or company code); 404 when unresolvable")
    @GetMapping("/branding")
    public ResponseEntity<ApiResponse<TenantBranding>> branding(
            @RequestParam(required = false) String host,
            @RequestParam(required = false) String company,
            HttpServletRequest request) {
        String effectiveHost = host != null && !host.isBlank() ? host : request.getServerName();
        TenantBranding branding = tenantBrandingService.resolve(effectiveHost, company)
                .orElseThrow(() -> new ApiException("Unknown tenant", HttpStatus.NOT_FOUND));
        return ResponseFactory.success("Tenant branding resolved", branding);
    }
}