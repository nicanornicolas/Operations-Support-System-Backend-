package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.service.TriggerPaymentService;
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
    private final AuditLogService auditLogService;
    private final TriggerPaymentService triggerPaymentService;

    @Operation(summary = "Initiate hotspot payment (public)")
    @PostMapping("/initiate")
    public ResponseEntity<ApiResponse<HotspotSessionResponse>> initiatePayment(@RequestBody HotspotPaymentRequest request) 
    {
        HotspotSession session = sessionService.initiateSession(request);

        auditLogService.log(request.getPhone(),
                AuditModules.PAYMENT_INTEGRATION, "Hotspot Payment Initiated",AuditModules.Action.POST,
                "Hotspot payment initiated — package: " + request.getPackageId(),"/api/v1/hotspot/initiate", true);
        return ResponseFactory.created("STK push sent. Please enter your M-Pesa PIN.",toResponse(session));
    }

    @Operation(summary = "Provision MikroTik to use RADIUS for hotspot")
    @PostMapping("/provision/radius/{deviceId}")
    public ResponseEntity<ApiResponse<Void>> provisionRadius(
            @PathVariable Long deviceId,
            @RequestParam String radiusServerIp,
            @RequestParam String radiusSecret
    ) {
        sessionService.provisionHotspotRadius(deviceId, radiusServerIp, radiusSecret);
        return ResponseFactory.success("MikroTik RADIUS provisioned successfully", null);
    }

    @Operation(summary = "Check reconnect status for a device (public)")
    @PostMapping("/reconnect")
    public ResponseEntity<ApiResponse<ReconnectResponse>> checkReconnect(@RequestBody HotspotConnectRequest request) {
        ReconnectResponse response = sessionService.checkReconnect(request.getMacAddress(), request.getClientIp());
        return ResponseFactory.success(response.getMessage(), response);
    }

    @Operation(summary = "Get saved devices for a phone number (public)")
    @GetMapping("/devices/{phoneNumber}")
    public ResponseEntity<ApiResponse<List<SavedDeviceResponse>>> getSavedDevices(@PathVariable String phoneNumber) {
        List<SavedDeviceResponse> devices = sessionService.getSavedDevices(phoneNumber);
        return ResponseFactory.success("Saved devices loaded", devices);
    }

    @Operation(summary = "Get active sessions for a device")
    @GetMapping("/sessions/active/{deviceId}")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> getActiveSessions(@PathVariable Long deviceId) {
        List<HotspotSessionResponse> sessions = sessionService.getActiveSessions(deviceId);
        return ResponseFactory.success("Active sessions loaded", sessions);
    }

    @Operation(summary = "Get session history by MAC address")
    @GetMapping("/sessions/mac/{macAddress}")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> getSessionsByMac(@PathVariable String macAddress) {
        List<HotspotSessionResponse> sessions = sessionService.getSessionsByMac(macAddress);
        return ResponseFactory.success("Session history loaded", sessions);
    }

    @Operation(summary = "Disconnect a session")
    @PostMapping("/sessions/{sessionId}/disconnect")
    public ResponseEntity<ApiResponse<Void>> disconnectSession(@PathVariable Long sessionId) {
        sessionService.disconnectSession(sessionId);
        return ResponseFactory.success("Session disconnected successfully", null);
    }

    @Operation(summary = "Hotspot payment callback (M-Pesa)")
    @PostMapping("/payment/callback")
    public ResponseEntity<String> hotspotPaymentCallback(@RequestBody MpesaCallbackDto callbackDto) {
        triggerPaymentService.handleCallback(callbackDto);
        auditLogService.log(
                "SAFARICOM",
                AuditModules.PAYMENT_INTEGRATION,
                AuditModules.Sub.PAYMENT_CALLBACK,
                AuditModules.Action.POST,
                "Hotspot payment callback received",
                "/api/v1/hotspot/payment/callback",
                true
        );
        return ResponseEntity.ok("OK");
    }
    
    private HotspotSessionResponse toResponse(HotspotSession s) {
        return sessionService.toSessionResponse(s);
    }
    
}