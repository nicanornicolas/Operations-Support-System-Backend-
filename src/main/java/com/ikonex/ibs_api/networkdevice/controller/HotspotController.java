package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.service.HotspotPaymentOrchestrator;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.service.UnifiedPaymentCallbackService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;


@RestController
@RequestMapping("/api/v1/hotspot")
@RequiredArgsConstructor
@Tag(name = "Hotspot", description = "Hotspot internet access — packages, payments, sessions")
@Slf4j
public class HotspotController {

    private final HotspotSessionService sessionService; 
    private final HotspotPaymentOrchestrator hotspotPaymentOrchestrator;
    private final AuditLogService auditLogService;
    private final UnifiedPaymentCallbackService unifiedPaymentCallbackService;

    @Operation(summary = "Initiate hotspot payment (public)")
    @PostMapping("/initiate")
    public ResponseEntity<ApiResponse<HotspotSessionResponse>> initiatePayment(@RequestBody HotspotPaymentRequest request) 
    {
        HotspotSession session = hotspotPaymentOrchestrator.initiateAndPay(request);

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

    @Operation(summary = "Fix existing MikroTik hotspot RADIUS settings without recreating RADIUS entry")
    @PostMapping("/provision/radius/{deviceId}/fixup")
    public ResponseEntity<ApiResponse<Void>> fixupRadius(@PathVariable Long deviceId) {
        sessionService.fixupHotspotRadiusProvisioning(deviceId);
        return ResponseFactory.success("MikroTik RADIUS fixup completed successfully", null);
    }

    @Operation(summary = "Issue a compensation voucher for a settled hotspot payment",
            description = "Re-instates a paid purchase that never connected. No GL posting (the sale was posted at "
                    + "settlement); the original session is revoked. Idempotent per payment.")
    @PostMapping("/vouchers/compensate")
    public ResponseEntity<ApiResponse<HotspotSessionResponse>> compensatePayment(
            @RequestBody CompensationVoucherRequest request) {
        java.util.UUID paymentId = sessionService.resolveCompensablePaymentId(
                request.getPaymentId(), request.getMpesaReceipt());
        HotspotSession voucher = sessionService.issueCompensationVoucher(paymentId);
        auditLogService.log(
                com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername(),
                AuditModules.PAYMENT_INTEGRATION,
                "Hotspot Compensation Voucher",
                AuditModules.Action.POST,
                "Compensation voucher " + voucher.getVoucherCode() + " for payment " + paymentId
                        + (request.getReason() != null ? " — " + request.getReason() : ""),
                "/api/v1/hotspot/vouchers/compensate",
                true);
        return ResponseFactory.created("Compensation voucher issued", toResponse(voucher));
    }

    @Operation(summary = "Create manual hotspot vouchers in bulk")
    @PostMapping("/vouchers/create")
    public ResponseEntity<ApiResponse<List<HotspotSession>>> createManualVouchers(
            @Valid @RequestBody ManualVoucherRequest request) {
        List<HotspotSession> sessions = sessionService.createManualVouchers(request);
        return ResponseFactory.created("Manual vouchers created successfully", sessions);
    }

    @Operation(summary = "Read voucher status from captive portal (public, read-only)")
    @GetMapping("/vouchers/{code}")
    public ResponseEntity<ApiResponse<HotspotSessionResponse>> getVoucherStatus(@PathVariable String code) {
        return ResponseFactory.success("Voucher status loaded",
                toResponse(sessionService.getVoucherStatus(code)));
    }

    @Operation(summary = "Manually activate a voucher code from the captive portal (public)")
    @PostMapping("/vouchers/activate")
    public ResponseEntity<ApiResponse<HotspotSessionResponse>> activateVoucher(
            @RequestBody VoucherActivationRequest request) {
        HotspotSession session = sessionService.activateVoucher(
                request.getVoucherCode(), request.getMacAddress(), request.getClientIp(),
                request.getRouterIdentity());
        auditLogService.log(
                "VOUCHER",
                AuditModules.PAYMENT_INTEGRATION,
                "Hotspot Voucher Activated",
                AuditModules.Action.POST,
                "Voucher activated — code: " + session.getVoucherCode() + ", MAC: " + session.getMacAddress(),
                "/api/v1/hotspot/vouchers/activate",
                true
        );
        return ResponseFactory.success("Voucher activated successfully. You are connected!", toResponse(session));
    }

    @Operation(summary = "Get hotspot voucher KPI statistics")
    @GetMapping("/vouchers/statistics")
    public ResponseEntity<ApiResponse<HotspotVoucherStatsResponse>> getVoucherStatistics(
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String companyId) {
        return ResponseFactory.success("Voucher statistics loaded",
                sessionService.getVoucherStats(stationId, companyId));
    }

    @Operation(summary = "Search hotspot vouchers for finance dashboard")
    @GetMapping("/vouchers")
    public ResponseEntity<ApiResponse<Page<HotspotSessionResponse>>> getVouchers(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String voucherState,
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String companyId,
            @RequestParam(defaultValue = "false") boolean issuedOnly,
            Pageable pageable) {
        return ResponseFactory.success("Vouchers loaded",
                sessionService.searchVouchers(search, voucherState, stationId, companyId, issuedOnly, pageable));
    }

    @Operation(summary = "Export hotspot vouchers as CSV")
    @GetMapping(value = "/vouchers/export/csv", produces = "text/csv")
    public ResponseEntity<byte[]> exportVouchersCsv(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String voucherState,
            @RequestParam(required = false) String voucherBatchId,
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String companyId) throws IOException {
        List<HotspotSessionResponse> rows = sessionService.exportVouchers(
                search, voucherState, voucherBatchId, stationId, companyId);
        StringWriter out = new StringWriter();
        try (CSVPrinter printer = new CSVPrinter(out, CSVFormat.RFC4180.builder()
                .setHeader("Code", "Package", "Status", "Voucher State", "Expires", "Created",
                        "Redeemed", "Price", "MAC", "Phone", "Batch", "Voucher Type")
                .build())) {
            for (HotspotSessionResponse row : rows) {
                printer.printRecord(
                        row.getVoucherCode(),
                        row.getPackageName(),
                        row.getSessionStatus(),
                        row.getVoucherState(),
                        row.getExpiresAt(),
                        row.getStartedAt(),
                        row.getRedeemedAt(),
                        row.getPackageCurrencyAmount(),
                        row.getMacAddress(),
                        row.getClientPhone(),
                        row.getVoucherBatchId(),
                        row.getVoucherType()
                );
            }
        }
        byte[] csv = ("\uFEFF" + out).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"vouchers-" + LocalDate.now() + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv);
    }

    @Operation(summary = "Get printable voucher batch")
    @GetMapping("/vouchers/export/print")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> exportVouchersPrint(
            @RequestParam String voucherBatchId,
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String companyId) {
        return ResponseFactory.success("Printable vouchers loaded",
                sessionService.getPrintableVouchers(voucherBatchId, stationId, companyId));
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

    @Operation(summary = "Get active sessions dashboard")
    @GetMapping("/sessions/active")
    public ResponseEntity<ApiResponse<Page<HotspotSessionResponse>>> getActiveSessionsDashboard(Pageable pageable) {
        return ResponseFactory.success("Active sessions loaded",
                sessionService.searchSessions(null, null, "ACTIVE", null, null, pageable));
    }

    @Operation(summary = "Get session history with filters")
    @GetMapping("/sessions/history")
    public ResponseEntity<ApiResponse<Page<HotspotSessionResponse>>> getSessionHistory(
            @RequestParam(required = false) String clientPhone,
            @RequestParam(required = false) Long deviceId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String voucherCode,
            @RequestParam(required = false) String voucherBatchId,
            @RequestParam(required = false) String voucherState,
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate,
            Pageable pageable) {
        return ResponseFactory.success("Session history loaded",
                sessionService.searchSessions(clientPhone, deviceId, status, startDate, endDate,
                        voucherCode, voucherBatchId, voucherState, stationId, companyId, pageable));
    }

    @Operation(summary = "Get session statistics per device or customer phone")
    @GetMapping("/sessions/statistics")
    public ResponseEntity<ApiResponse<HotspotSessionStatsResponse>> getSessionStatistics(
            @RequestParam(required = false) Long deviceId,
            @RequestParam(required = false) String clientPhone) {
        return ResponseFactory.success("Session statistics loaded",
                sessionService.getSessionStats(deviceId, clientPhone));
    }

    @Operation(summary = "Get session history by MAC address")
    @GetMapping("/sessions/mac/{macAddress}")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> getSessionsByMac(@PathVariable String macAddress) {
        List<HotspotSessionResponse> sessions = sessionService.getSessionsByMac(macAddress);
        return ResponseFactory.success("Session history loaded", sessions);
    }

    @Operation(summary = "Disconnect a session")
    @PostMapping("/sessions/{sessionId}/disconnect")
    public ResponseEntity<ApiResponse<Void>> disconnectSession(@PathVariable Long sessionId,
                                                               @RequestParam(required = false) String reason) {
        sessionService.disconnectSession(sessionId);
        auditLogService.log(
                com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername(),
                AuditModules.PAYMENT_INTEGRATION,
                "Hotspot Session Disconnected",
                AuditModules.Action.POST,
                "Disconnected hotspot session " + sessionId + (reason != null && !reason.isBlank() ? " — " + reason : ""),
                "/api/v1/hotspot/sessions/" + sessionId + "/disconnect",
                true);
        return ResponseFactory.success("Session disconnected successfully", null);
    }

    @Operation(summary = "Receive RADIUS hotspot accounting event")
    @PostMapping("/radius/accounting")
    public ResponseEntity<ApiResponse<Void>> radiusAccounting(@RequestBody HotspotAccountingRequest request) {
        sessionService.handleRadiusAccounting(request);
        return ResponseFactory.success("RADIUS accounting processed", null);
    }

    @Deprecated
    @Operation(summary = "Hotspot payment callback (M-Pesa) - DEPRECATED: Use /api/v1/payments/mpesa/callback instead")
    @PostMapping("/payment/callback")
    public ResponseEntity<String> hotspotPaymentCallback(@RequestBody MpesaCallbackDto callbackDto) {
        log.warn("Deprecated endpoint /api/v1/hotspot/payment/callback called. Use /api/v1/payments/mpesa/callback instead.");
        unifiedPaymentCallbackService.processCallback(callbackDto);
        auditLogService.log(
                "SAFARICOM",
                AuditModules.PAYMENT_INTEGRATION,
                AuditModules.Sub.PAYMENT_CALLBACK,
                AuditModules.Action.POST,
                "Hotspot payment callback received (deprecated endpoint)",
                "/api/v1/hotspot/payment/callback",
                true
        );
        return ResponseEntity.ok("OK");
    }
    
    private HotspotSessionResponse toResponse(HotspotSession s) {
        return sessionService.toSessionResponse(s);
    }
    
}
