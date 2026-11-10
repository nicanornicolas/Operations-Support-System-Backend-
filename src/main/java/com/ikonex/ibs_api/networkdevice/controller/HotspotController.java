package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.service.HotspotPaymentOrchestrator;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.networkdevice.service.PublicVoucherRateLimiter;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import jakarta.servlet.http.HttpServletRequest;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.service.UnifiedPaymentCallbackService;
import com.ikonex.ibs_api.systemsetup.dto.PackageCatalogDocs;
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
    private final com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService networkDeviceService;
    private final com.ikonex.ibs_api.paymentintegration.service.PaymentCallbackGateway paymentCallbackGateway;
    private final com.ikonex.ibs_api.radius.service.RadiusTenantResolver radiusTenantResolver;
    private final AuditLogService auditLogService;
    private final UnifiedPaymentCallbackService unifiedPaymentCallbackService;
    private final PublicVoucherRateLimiter publicVoucherRateLimiter;
    private final com.ikonex.ibs_api.paymentintegration.service.StkStatusCheck stkStatusCheck;

    @Operation(summary = "Initiate hotspot payment (public)")
    @PostMapping("/initiate")
    @PublicEndpoint("POST /api/v1/hotspot/initiate — captive-portal STK push trigger")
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
    @RequiresPermission(menu = "NETWORK", action = Action.EDIT)
    public ResponseEntity<ApiResponse<Void>> provisionRadius(
            @PathVariable Long deviceId,
            @RequestParam String radiusServerIp,
            @RequestParam String radiusSecret
    ) {
        // RADIUS settings (with their secret) are pushed to the router: own company's router only
        networkDeviceService.findById(deviceId);
        sessionService.provisionHotspotRadius(deviceId, radiusServerIp, radiusSecret);
        return ResponseFactory.success("MikroTik RADIUS provisioned successfully", null);
    }

    @Operation(summary = "Fix existing MikroTik hotspot RADIUS settings without recreating RADIUS entry")
    @PostMapping("/provision/radius/{deviceId}/fixup")
    @RequiresPermission(menu = "NETWORK", action = Action.EDIT)
    public ResponseEntity<ApiResponse<Void>> fixupRadius(@PathVariable Long deviceId) {
        networkDeviceService.findById(deviceId);
        sessionService.fixupHotspotRadiusProvisioning(deviceId);
        return ResponseFactory.success("MikroTik RADIUS fixup completed successfully", null);
    }

    @Operation(summary = "Issue a compensation voucher for a settled hotspot payment",
            description = "Re-instates a paid purchase that never connected. No GL posting (the sale was posted at "
                    + "settlement); the original session is revoked. Idempotent per payment.")
    @PostMapping("/vouchers/compensate")
    @RequiresPermission(menu = "FINANCE_VOUCHERS", action = Action.EDIT)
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

    public static final String IDEMPOTENT_REPLAY_HEADER = "Idempotent-Replayed";

    @Operation(summary = "Create manual hotspot vouchers in bulk",
            description = """
                    Mints `count` (1..500) non-revenue HOTSPOT vouchers (voucherType DEMO or MIGRATION) for one
                    package of the caller's tenant. Roles: SYSADMIN, ADMIN, 01, 02 only (03 and below get 403).
                    PAID stock is refused with 400: sold vouchers are minted as a finance voucher batch
                    (POST /api/v1/finance/voucher-batches), which records the sale.

                    Tenant: from the JWT. Non-SYSADMIN callers may omit companyId; a different companyId is 403.
                    SYSADMIN must pick a tenant (companyId in the body or the tenant-context header), else
                    400 COMPANY_CONTEXT_REQUIRED. Station-bound roles are locked to their station.
                    Router: deviceId (an active MikroTik of that tenant) locks redemption to that router; without
                    it, the lowest-id active MikroTik of the tenant (and station) is used. None is
                    400 NO_ROUTER_IN_SCOPE. There is no cross-tenant fallback.

                    Package guard: 404 PACKAGE_NOT_FOUND (missing or another tenant's), 422
                    PACKAGE_NOT_SELLABLE_FOR_PRODUCT (not serviceType HOTSPOT), 409 PACKAGE_INACTIVE,
                    409 PACKAGE_NOT_APPROVED. Errors carry the code in data.code.

                    Idempotency: optional `Idempotency-Key` header (<=128 chars), scoped per company. A retry with
                    the same key and body returns the original vouchers (201, header Idempotent-Replayed: true,
                    nothing minted). Same key, different body: 422 IDEMPOTENCY_KEY_REUSED. Concurrent duplicate:
                    409 IDEMPOTENCY_KEY_IN_PROGRESS (retry to get the result).

                    Response: array of HotspotSessionResponse (same shape as GET /vouchers rows). All rows share
                    voucherBatchId (stable, unique: VBH-yyyyMMdd-HHmmss-XXXXXX). Router credentials are never
                    included. Expiry: the validity clock starts at first use; startedAt and expiresAt are null
                    until the voucher is redeemed.

                    """ + PackageCatalogDocs.SOURCE_OF_TRUTH)
    @PostMapping("/vouchers/create")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @RequiresPermission(menu = "FINANCE_VOUCHERS", action = Action.CREATE)
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> createManualVouchers(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ManualVoucherRequest request) {
        HotspotSessionService.VoucherMintResult result = sessionService.createManualVouchers(request, idempotencyKey);
        List<HotspotSessionResponse> body = result.sessions().stream().map(this::toResponse).toList();
        ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> response = ResponseFactory.created(
                result.replayed()
                        ? "Vouchers already created for this Idempotency-Key"
                        : "Manual vouchers created successfully",
                body);
        if (!result.replayed()) {
            return response;
        }
        return ResponseEntity.status(response.getStatusCode())
                .header(IDEMPOTENT_REPLAY_HEADER, "true")
                .body(response.getBody());
    }

    @Operation(summary = "Read voucher status from captive portal (public, read-only)",
            description = "Anonymous. Returns PublicVoucherResponse only (state, expiry, package, masked MAC); no "
                    + "phone, receipt, IP, tenant or batch. Rate limited per source IP "
                    + "(hotspot.public-voucher.rate-limit.*, default 20/min, shared with /vouchers/activate): "
                    + "429 RATE_LIMITED.")
    @GetMapping("/vouchers/{code}")
    @PublicEndpoint("GET /api/v1/hotspot/vouchers/{code} — captive-portal voucher status (read-only)")
    public ResponseEntity<ApiResponse<PublicVoucherResponse>> getVoucherStatus(@PathVariable String code,
                                                                               HttpServletRequest servletRequest) {
        // Only wrong codes count against the limit. The portal asks for the status of the
        // customer's own code every 5 seconds while it waits for the payment, and every
        // customer at a site reaches us from the same address: counting those calls cut
        // customers off from their "You're connected" screen as soon as two paid together.
        // Guessing codes still produces misses, and misses are limited.
        com.ikonex.ibs_api.networkdevice.entity.HotspotSession session;
        try {
            session = sessionService.getVoucherStatus(code);
        } catch (com.ikonex.ibs_api.common.exception.ApiException ex) {
            publicVoucherRateLimiter.check(servletRequest);
            throw ex;
        }
        // Still waiting for the payment: ask Safaricom (at most every few seconds per payment)
        // rather than wait for its callback, which can take long or never come. A paid prompt is
        // settled and provisioned here, and the answer below already says connected.
        if ("PENDING".equalsIgnoreCase(session.getSessionStatus())) {
            stkStatusCheck.checkWhileWaiting(session.getId());
            session = sessionService.getVoucherStatus(code);
        }
        return ResponseFactory.success("Voucher status loaded", sessionService.toPublicVoucherResponse(session));
    }

    @Operation(summary = "Already paid: get a paid package back with the phone number and M-Pesa code (public)",
            description = "Anonymous, router-bound (rid/sig). The package moves to this device (one device per "
                    + "purchase). Same per-IP rate limit as voucher activation (429 RATE_LIMITED); 5 wrong codes per "
                    + "phone number in 15 minutes pause it (429 TOO_MANY_ATTEMPTS); 404 PURCHASE_NOT_FOUND when "
                    + "the code is not this number's paid purchase on this network. Response is PublicVoucherResponse.")
    @PostMapping("/reconnect-by-receipt")
    @PublicEndpoint("POST /api/v1/hotspot/reconnect-by-receipt — captive-portal 'already paid' with the M-Pesa code")
    public ResponseEntity<ApiResponse<PublicVoucherResponse>> reconnectByReceipt(
            @RequestBody ReconnectByReceiptRequest request, HttpServletRequest servletRequest) {
        publicVoucherRateLimiter.check(servletRequest);
        HotspotSession session = sessionService.reconnectByReceipt(
                request.getPhone(), request.getMpesaCode(), request.getMacAddress(), request.getClientIp());
        auditLogService.log(
                "HOTSPOT_CUSTOMER",
                AuditModules.PAYMENT_INTEGRATION,
                "Hotspot Package Reconnected With M-Pesa Code",
                AuditModules.Action.POST,
                "Session " + session.getId() + " moved to MAC " + session.getMacAddress(),
                "/api/v1/hotspot/reconnect-by-receipt",
                true
        );
        return ResponseFactory.success("Welcome back. You are connected again.",
                sessionService.toPublicVoucherResponse(session));
    }

    @Operation(summary = "Manually activate a voucher code from the captive portal (public)",
            description = "Anonymous. Response is PublicVoucherResponse (see GET /vouchers/{code}); same per-IP "
                    + "rate limit, 429 RATE_LIMITED.")
    @PostMapping("/vouchers/activate")
    @PublicEndpoint("POST /api/v1/hotspot/vouchers/activate — captive-portal voucher activation")
    public ResponseEntity<ApiResponse<PublicVoucherResponse>> activateVoucher(
            @RequestBody VoucherActivationRequest request, HttpServletRequest servletRequest) {
        publicVoucherRateLimiter.check(servletRequest);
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
        return ResponseFactory.success("Voucher activated successfully. You are connected!",
                sessionService.toPublicVoucherResponse(session));
    }

    @Operation(summary = "Get hotspot voucher KPI statistics",
            description = """
                    Scope: the caller's tenant (non-SYSADMIN locked to JWT company, 403 on another; SYSADMIN:
                    tenant context, else companyId, else all tenants) and station (03 locked to its station).
                    Row set: voucher rows created in [from, to] (Africa/Nairobi dates, inclusive, optional)
                    matching source = ALL (default, same as GET /vouchers) | MINTED (admin/finance) | PURCHASED (paid M-Pesa, HOT-*); unpaid PENDING/FAILED purchase attempts are excluded.
                    usedCodes = redeemed_at set, or a paid purchase (mpesa_reference set); unusedCodes = not used and ACTIVE;
                    expiredUnusedCodes = not used and EXPIRED; batches = distinct voucherBatchId;
                    redemptionRatePercent = round(used * 100 / total).
                    Batch-ledger KPIs (money, GL) come from GET /api/v1/finance/voucher-batches instead.""")
    @GetMapping("/vouchers/statistics")
    @RequiresPermission(menu = "FINANCE_VOUCHERS")
    public ResponseEntity<ApiResponse<HotspotVoucherStatsResponse>> getVoucherStatistics(
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String source) {
        return ResponseFactory.success("Voucher statistics loaded",
                sessionService.getVoucherStats(stationId, companyId, from, to, source));
    }

    @Operation(summary = "Search hotspot vouchers for finance dashboard",
            description = """
                    Spring Page of HotspotSessionResponse (content, totalElements, totalPages, number, size;
                    ?page=0&size=20&sort=createdAt,desc). Same tenant/station scope as /vouchers/statistics.
                    voucherState: UNUSED | USED | EXPIRED | VOID | PENDING | FAILED | ALL.
                    source: MINTED | PURCHASED | ALL (default ALL, same default and row set as /vouchers/statistics:
                    unpaid PENDING/FAILED purchase attempts are hidden unless voucherState=PENDING or FAILED).""")
    @GetMapping("/vouchers")
    @RequiresPermission(menu = "FINANCE_VOUCHERS")
    public ResponseEntity<ApiResponse<Page<HotspotSessionResponse>>> getVouchers(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String voucherState,
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String source,
            @RequestParam(defaultValue = "false") boolean issuedOnly,
            Pageable pageable) {
        return ResponseFactory.success("Vouchers loaded",
                sessionService.searchVouchers(search, voucherState, stationId, companyId, source, issuedOnly, pageable));
    }

    @Operation(summary = "Export hotspot vouchers as CSV")
    @GetMapping(value = "/vouchers/export/csv", produces = "text/csv")
    @RequiresPermission(menu = "FINANCE_VOUCHERS")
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
    @RequiresPermission(menu = "FINANCE_VOUCHERS")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> exportVouchersPrint(
            @RequestParam String voucherBatchId,
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String companyId) {
        return ResponseFactory.success("Printable vouchers loaded",
                sessionService.getPrintableVouchers(voucherBatchId, stationId, companyId));
    }

    @Operation(summary = "Check reconnect status for a device and sign it back in (public)",
            description = "Anonymous; same per-IP rate limit as voucher activation. A device with paid time "
                    + "left is signed back in when the serving router sees its MAC at clientIp.")
    @PostMapping("/reconnect")
    @PublicEndpoint("POST /api/v1/hotspot/reconnect — captive-portal reconnect status")
    public ResponseEntity<ApiResponse<ReconnectResponse>> checkReconnect(@RequestBody HotspotConnectRequest request,
                                                                         HttpServletRequest servletRequest) {
        publicVoucherRateLimiter.check(servletRequest);
        ReconnectResponse response = sessionService.checkReconnect(request.getMacAddress(), request.getClientIp());
        return ResponseFactory.success(response.getMessage(), response);
    }

    @Operation(summary = "Get saved devices for a phone number (public)")
    @GetMapping("/devices/{phoneNumber}")
    @PublicEndpoint("GET /api/v1/hotspot/devices/{phoneNumber} — captive-portal saved devices")
    public ResponseEntity<ApiResponse<List<SavedDeviceResponse>>> getSavedDevices(@PathVariable String phoneNumber) {
        List<SavedDeviceResponse> devices = sessionService.getSavedDevices(phoneNumber);
        return ResponseFactory.success("Saved devices loaded", devices);
    }

    @Operation(summary = "Get active sessions for a device")
    @GetMapping("/sessions/active/{deviceId}")
    @RequiresPermission(menu = "NETWORK")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> getActiveSessions(@PathVariable Long deviceId) {
        List<HotspotSessionResponse> sessions = sessionService.getActiveSessions(deviceId);
        return ResponseFactory.success("Active sessions loaded", sessions);
    }

    @Operation(summary = "Get active sessions dashboard")
    @GetMapping("/sessions/active")
    @RequiresPermission(menu = "NETWORK")
    public ResponseEntity<ApiResponse<Page<HotspotSessionResponse>>> getActiveSessionsDashboard(Pageable pageable) {
        return ResponseFactory.success("Active sessions loaded",
                sessionService.searchSessions(null, null, "ACTIVE", null, null, pageable));
    }

    @Operation(summary = "Get session history with filters")
    @GetMapping("/sessions/history")
    @RequiresPermission(menu = "NETWORK")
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
    @RequiresPermission(menu = "NETWORK")
    public ResponseEntity<ApiResponse<HotspotSessionStatsResponse>> getSessionStatistics(
            @RequestParam(required = false) Long deviceId,
            @RequestParam(required = false) String clientPhone) {
        return ResponseFactory.success("Session statistics loaded",
                sessionService.getSessionStats(deviceId, clientPhone));
    }

    @Operation(summary = "Get session history by MAC address")
    @GetMapping("/sessions/mac/{macAddress}")
    @RequiresPermission(menu = "NETWORK")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> getSessionsByMac(@PathVariable String macAddress) {
        List<HotspotSessionResponse> sessions = sessionService.getSessionsByMac(macAddress);
        return ResponseFactory.success("Session history loaded", sessions);
    }

    @Operation(summary = "Disconnect a session")
    @PostMapping("/sessions/{sessionId}/disconnect")
    @RequiresPermission(menu = "NETWORK", action = Action.EDIT)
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
    @PublicEndpoint("POST /api/v1/hotspot/radius/accounting — RADIUS accounting callback (API-key/IP gated)")
    public ResponseEntity<ApiResponse<Void>> radiusAccounting(@RequestBody HotspotAccountingRequest request) {
        radiusTenantResolver.call(
                radiusTenantResolver.forAccounting(request.getNasIpAddress(), request.getUsername(), request.getCallingStationId()),
                "radius:accounting", () -> {
                    sessionService.handleRadiusAccounting(request);
                    return null;
                });
        return ResponseFactory.success("RADIUS accounting processed", null);
    }

    @Deprecated
    @Operation(summary = "Hotspot payment callback (M-Pesa) - DEPRECATED: Use /api/v1/payments/mpesa/callback instead")
    @PostMapping("/payment/callback")
    @PublicEndpoint("POST /api/v1/hotspot/payment/callback — deprecated M-Pesa callback (IP/token gated)")
    public ResponseEntity<String> hotspotPaymentCallback(@RequestBody MpesaCallbackDto callbackDto) {
        log.warn("Deprecated endpoint /api/v1/hotspot/payment/callback called. Use /api/v1/payments/mpesa/callback instead.");
        paymentCallbackGateway.process(callbackDto);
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
