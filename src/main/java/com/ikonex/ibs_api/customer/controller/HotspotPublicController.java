package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.NearbyDeviceResponse;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.service.NetPackageService;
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
@Tag(name = "Hotspot Public", description = "Public captive portal endpoints for unauthenticated subscribers")
public class HotspotPublicController {

    /** Per-source rate limit for the device-discovery endpoint (fixes DoS). */
    private static final int NEARBY_LIMIT_MAX = 6;
    private static final long NEARBY_LIMIT_WINDOW_MS = 60_000L;
    private static final Map<String, Deque<Long>> NEARBY_CALLS = new ConcurrentHashMap<>();

    private final NetPackageService netPackageService;
    private final HotspotSessionService hotspotSessionService;

    @GetMapping("/packages")
    @Operation(summary = "Get active packages for public hotspot captive portal (No Auth Required)")
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> getPublicHotspotPackages(
            @RequestParam(required = false) String category) {
        List<NetPackageResponse> activePackages = category == null || category.isBlank()
                ? netPackageService.getAllActivePublic()
                : netPackageService.getActiveByCategoryPublic(category);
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