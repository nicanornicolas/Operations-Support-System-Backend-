package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.service.NetPackageService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/hotspot")
@RequiredArgsConstructor
@Tag(name = "Hotspot", description = "Hotspot internet access — packages, payments, sessions")
public class HotspotController {

    private final HotspotSessionService sessionService;
    private final NetPackageService netPackageService;   // your existing service
    private final AuditLogService auditLogService;

  

    @Operation(summary = "Get active internet packages (public)")
    @GetMapping("/packages")
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> getPackages(
            @RequestParam(required = false) String category) {

        List<NetPackageResponse> packages = category != null
                ? netPackageService.getByCategory(category)
                : netPackageService.getAllActive();

        return ResponseFactory.success("Packages loaded", packages);
    }

    // ── PUBLIC: Get saved devices for a phone number ──────────────────────

    @Operation(summary = "Get saved devices for a phone number (public)")
    @GetMapping("/saved-devices/{phoneNumber}")
    public ResponseEntity<ApiResponse<List<SavedDeviceResponse>>> getSavedDevices(
            @PathVariable String phoneNumber) {

        return ResponseFactory.success("Saved devices loaded",
                sessionService.getSavedDevices(phoneNumber));
    }

    // ── PUBLIC: Reconnection check ────────────────────────────────────────

    @Operation(summary = "Check if MAC has active session (called on WiFi connect)")
    @GetMapping("/reconnect")
    public ResponseEntity<ApiResponse<ReconnectResponse>> checkReconnect(
            @RequestParam String mac,
            @RequestParam(required = false) String ip) {

        ReconnectResponse response = sessionService.checkReconnect(mac, ip);

        auditLogService.log(mac,
                AuditModules.SYSTEM_SETUP, "Hotspot Reconnect Check",
                AuditModules.Action.GET,
                "Reconnect check for MAC: " + mac + " — active: " + response.isHasActiveSession(),
                "/api/v1/hotspot/reconnect", true);

        return ResponseFactory.success("Reconnect check complete", response);
    }

    // ── PUBLIC: Initiate payment ──────────────────────────────────────────

    @Operation(summary = "Initiate hotspot payment (public)")
    @PostMapping("/initiate")
    public ResponseEntity<ApiResponse<HotspotSessionResponse>> initiatePayment(
            @RequestBody HotspotPaymentRequest request) {

        HotspotSession session = sessionService.initiateSession(request);

        auditLogService.log(request.getPhone(),
                AuditModules.PAYMENT_INTEGRATION, "Hotspot Payment Initiated",
                AuditModules.Action.POST,
                "Hotspot payment initiated — package: " + request.getPackageId(),
                "/api/v1/hotspot/initiate", true);

        return ResponseFactory.created("STK push sent. Please enter your M-Pesa PIN.",
                toResponse(session));
    }


    @Operation(summary = "Get active sessions for a device (admin)")
    @GetMapping("/sessions/{deviceId}")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> getActiveSessions(
            @PathVariable Long deviceId) {

        return ResponseFactory.success("Active sessions loaded",
                sessionService.getActiveSessions(deviceId));
    }

  
    @Operation(summary = "Get session history for a MAC address (admin)")
    @GetMapping("/history/{mac}")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> getSessionHistory(
            @PathVariable String mac) {

        return ResponseFactory.success("Session history loaded",
                sessionService.getSessionsByMac(mac));
    }


    @Operation(summary = "Disconnect a session (admin)")
    @DeleteMapping("/sessions/{sessionId}")
    public ResponseEntity<ApiResponse<Void>> disconnect(@PathVariable Long sessionId) {
        sessionService.disconnectSession(sessionId);
        return ResponseFactory.success("Session disconnected", null);
    }


    private HotspotSessionResponse toResponse(HotspotSession s) {
        HotspotSessionResponse r = new HotspotSessionResponse();
        r.setSessionId(s.getId());
        r.setMacAddress(s.getMacAddress());
        r.setClientPhone(s.getClientPhone());
        r.setPayerPhone(s.getPayerPhone());
        r.setPackageName(s.getPackageName());
        r.setAmountPaid(s.getAmountPaid());
        r.setSessionStatus(s.getSessionStatus());
        r.setStartedAt(s.getStartedAt());
        r.setExpiresAt(s.getExpiresAt());
        return r;
    }
}