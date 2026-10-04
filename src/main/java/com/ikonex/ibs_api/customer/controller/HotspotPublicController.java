package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.NearbyDeviceResponse;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.networkdevice.service.HotspotPackageCatalogService;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.systemsetup.dto.PackageCatalogDocs;
import com.ikonex.ibs_api.systemsetup.dto.PublicPackageResponse;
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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/v1/hotspot")
@RequiredArgsConstructor
@PublicEndpoint("Hotspot captive portal: public package catalog and device discovery (permitAll in SecurityConfig)")
@Tag(name = "Hotspot Public", description = "Public captive portal endpoints for unauthenticated subscribers")
public class HotspotPublicController {

    /** Per-source rate limit for the device-discovery endpoint (fixes DoS). */
    private static final int NEARBY_LIMIT_MAX = 6;
    private static final long NEARBY_LIMIT_WINDOW_MS = 60_000L;
    private static final Map<String, Deque<Long>> NEARBY_CALLS = new ConcurrentHashMap<>();

    private final HotspotPackageCatalogService hotspotPackageCatalogService;
    private final HotspotSessionService hotspotSessionService;

    @GetMapping("/packages")
    @Operation(summary = "Get active packages for public hotspot captive portal (No Auth Required)",
            description = """
                    One tenant's active + approved packages. Tenant resolution, in order: routerIdentity (RouterOS
                    identity, unique active MikroTik) -> clientIp (strict hotspot-subnet match) -> companyId.
                    A router/companyId disagreement is 400 HOTSPOT_TENANT_MISMATCH. Nothing resolvable: 400
                    HOTSPOT_TENANT_UNRESOLVED (hotspot.public-packages.allow-unscoped=true is an emergency switch
                    that serves every tenant's list again, WARN logged per call with request id). Accepting a bare
                    companyId is by design: price lists are public marketing data, not secrets. serviceType: HOTSPOT (default) | TV | ALL. category filters the
                    duration bucket (Hourly, Daily, ...). Items keep the admin field names minus staff fields;
                    `ip` is accepted as an alias of clientIp.

                    """ + PackageCatalogDocs.SOURCE_OF_TRUTH)
    public ResponseEntity<ApiResponse<List<PublicPackageResponse>>> getPublicHotspotPackages(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String routerIdentity,
            @RequestParam(required = false) String clientIp,
            @RequestParam(required = false) String ip,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String serviceType) {
        String effectiveIp = clientIp != null && !clientIp.isBlank() ? clientIp : ip;
        List<PublicPackageResponse> activePackages = hotspotPackageCatalogService.catalog(
                routerIdentity, effectiveIp, companyId, category, serviceType);
        return ResponseFactory.success("Active packages retrieved successfully", activePackages);
    }

    @GetMapping("/nearby-devices")
    @Operation(summary = "Discover nearby smart devices on the local MikroTik subnet (No Auth Required, masked MACs)")
    public ResponseEntity<ApiResponse<List<NearbyDeviceResponse>>> getNearbyDevices(
            @RequestParam(required = false) String ip,
            HttpServletRequest servletRequest) {
        String sourceKey = firstForwarded(servletRequest);
        if (!allowNearbyDiscovery(sourceKey)) {
            throw new ApiException("Too many discovery requests. Please retry in a minute.",
                    HttpStatus.TOO_MANY_REQUESTS);
        }
        // The captive-portal redirect injects the client's lease IP; the public
        // source address is the MikroTik uplink (NAT), so `ip` is taken from the
        // portal query param. Subnet-gate validation still happens server-side.
        List<NearbyDeviceResponse> devices = hotspotSessionService.getNearbyDevices(ip);
        return ResponseFactory.success("Nearby devices retrieved successfully", devices);
    }

    private String firstForwarded(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private boolean allowNearbyDiscovery(String key) {
        long now = System.currentTimeMillis();
        Deque<Long> calls = NEARBY_CALLS.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (calls) {
            while (!calls.isEmpty() && now - calls.peekFirst() > NEARBY_LIMIT_WINDOW_MS) {
                calls.pollFirst();
            }
            if (calls.size() >= NEARBY_LIMIT_MAX) {
                return false;
            }
            calls.addLast(now);
            if (NEARBY_CALLS.size() > 10_000) {
                NEARBY_CALLS.entrySet().removeIf(e ->
                        e.getValue().isEmpty() || now - e.getValue().peekLast() > 5 * NEARBY_LIMIT_WINDOW_MS);
            }
            return true;
        }
    }
}