package com.ikonex.ibs_api.networkdevice.controller;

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

    public HotspotBrandingController(TunnelSettings tunnelSettings) {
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