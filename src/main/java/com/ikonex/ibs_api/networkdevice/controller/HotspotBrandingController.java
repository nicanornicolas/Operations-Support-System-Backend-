package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.networkdevice.portal.HotspotLoginPageService;
import com.ikonex.ibs_api.networkdevice.portal.PortalContextResponse;
import com.ikonex.ibs_api.networkdevice.portal.PortalRouterContext;
import com.ikonex.ibs_api.networkdevice.portal.RouterIdSigner;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import org.springframework.web.bind.annotation.RequestParam;
import com.ikonex.ibs_api.networkdevice.service.TunnelSettings;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Track 1 (Phase 1C) — hotspot branding asset served to RouterOS
 * {@code /tool fetch} (no JWT possible on that path). The captive-portal page
 * is public by design; it contains no secrets. Company codes are checked
 * against the same allowlist used by the tunnel allocator, so an unknown code
 * returns 404 instead of the file.
 */
@RestController
@RequestMapping("/api/v1/hotspot/branding")
@PublicEndpoint("Captive-portal branding assets — served to RouterOS /tool fetch (no JWT)")
@Tag(name = "Hotspot Branding", description = "Captive-portal branding assets for RouterOS tool fetch")
public class HotspotBrandingController {

    private final TunnelSettings tunnelSettings;
    private final String defaultTemplate;

    private final RouterIdSigner routerIdSigner;
    private final HotspotLoginPageService loginPageService;
    private final NetworkDeviceRepository deviceRepository;
    private final CompanyRepository companyRepository;
    private final HotspotSessionService hotspotSessionService;
    private final TenantRunner tenantRunner;

    public HotspotBrandingController(TunnelSettings tunnelSettings, RouterIdSigner routerIdSigner,
                                     HotspotLoginPageService loginPageService, NetworkDeviceRepository deviceRepository,
                                     CompanyRepository companyRepository, HotspotSessionService hotspotSessionService,
                                     TenantRunner tenantRunner) {
        this.routerIdSigner = routerIdSigner;
        this.loginPageService = loginPageService;
        this.deviceRepository = deviceRepository;
        this.companyRepository = companyRepository;
        this.hotspotSessionService = hotspotSessionService;
        this.tenantRunner = tenantRunner;
        this.tunnelSettings = tunnelSettings;
        this.defaultTemplate = loadTemplate();
    }

    @Operation(summary = "Serve a branded captive login page for a company code")
    @GetMapping(value = "/{companyCode}/login.html", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> loginPage(@PathVariable String companyCode) {
        String company = companyCode == null ? "" : companyCode.trim();
        if (company.isBlank() || !tunnelSettings.isCompanyAllowed(company)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Not found");
        }
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_HTML)
                .body(render(company));
    }

    @Operation(summary = "Serve one router's hotspot login page (signed router id; fetched by RouterOS /tool fetch)")
    @GetMapping(value = "/router/{rid}/login.html", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> routerLoginPage(@PathVariable String rid, @RequestParam(required = false) String sig) {
        // the signature in the address proves the caller already holds this router's id
        // one platform-scope block: the router and its company are read before any company is known
        return tenantRunner.callAsPlatform("portal:login-page", () -> routerIdSigner.verify(rid, sig)
                .flatMap(deviceRepository::findByPublicId)
                .filter(device -> Boolean.TRUE.equals(device.getActive()))
                .map(device -> ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(loginPageService.render(device)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body("Not found")));
    }

    @Operation(summary = "Company shown on the hotspot purchase page",
            description = """
                    Name, logo, colours and support contacts of the company whose router served the
                    customer. The company comes from the signed router id (X-Hotspot-Router /
                    X-Hotspot-Router-Sig, or rid / sig); until every router has its signed login page,
                    routerIdentity, clientIp and company are accepted with the same rules as the package
                    list. 404 when no company can be resolved: the page then shows a neutral name.
                    """)
    @GetMapping("/portal-context")
    public ResponseEntity<ApiResponse<PortalContextResponse>> portalContext(
            @RequestParam(required = false) String routerIdentity,
            @RequestParam(required = false) String clientIp,
            @RequestParam(required = false) String company) {
        boolean verified = PortalRouterContext.current().isPresent();
        Company owner = hotspotSessionService.resolvePortalCompanyId(routerIdentity, clientIp, company)
                // read under the request's own binding: no company switch once the request has queried
                .flatMap(companyRepository::findByCode)
                .filter(c -> Boolean.TRUE.equals(c.getIsActive()))
                .orElseThrow(() -> new ApiException("Unknown hotspot", HttpStatus.NOT_FOUND));
        return ResponseFactory.success("Hotspot portal context resolved", new PortalContextResponse(
                owner.getCode(), owner.getName(), owner.getLogoUrl(), owner.getPrimaryColor(),
                owner.getSecondaryColor(), owner.getSupportPhone(), owner.getSupportEmail(), verified));
    }

    private String render(String company) {
        return defaultTemplate.replace("${company}", company);
    }

    private String loadTemplate() {
        try {
            ClassPathResource resource = new ClassPathResource("hotspot/branding/login.html");
            if (resource.exists()) {
                return new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ignored) {
        }
        return "<!DOCTYPE html><html><body><h1>${company}</h1><p>Connect to Wi-Fi</p></body></html>";
    }
}