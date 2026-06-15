package com.ikonex.ibs_api.customer.hotspot.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.customer.hotspot.dto.*;
import com.ikonex.ibs_api.customer.hotspot.payment.HotspotPaymentIntegrationService;
import com.ikonex.ibs_api.customer.hotspot.service.HotspotPackageService;
import com.ikonex.ibs_api.customer.hotspot.service.HotspotVoucherSessionService;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/hotspot")
@RequiredArgsConstructor
@Tag(name = "Hotspot Module", description = "Real ISP Hotspot Billing and Voucher System")
public class HotspotVoucherController {

    private final HotspotPackageService packageService;
    private final HotspotVoucherSessionService sessionService;
    private final HotspotPaymentIntegrationService paymentService;

    @GetMapping("/packages")
    @Operation(summary = "List all active hotspot packages", description = "Retrieve a list of available hotspot plans with pricing and duration. This endpoint is used by the captive portal.")
    public ResponseEntity<ApiResponse<List<HotspotPackageResponse>>> getPackages() {
        return ResponseFactory.success("Packages retrieved successfully", packageService.getActivePackages());
    }

    @PostMapping("/purchase")
    @Operation(summary = "Purchase a hotspot voucher", description = "Triggers an M-Pesa STK push for the selected package. Voucher is generated after payment success. Payload example: { 'packageId': 'UUID', 'phoneNumber': '07...' }")
    public ResponseEntity<ApiResponse<TriggerPaymentResponse>> purchaseVoucher(@Valid @RequestBody HotspotPurchaseRequest request) {
        return ResponseFactory.success("Payment initiated. Please check your phone.", paymentService.initiatePurchase(request));
    }

    @PostMapping("/authenticate")
    @Operation(summary = "Authenticate with voucher code", description = "Validates the voucher code and creates a hotspot session on the MikroTik router. Payload example: { 'code': 'VOUCHER', 'macAddress': 'AA:BB...', 'ipAddress': '192.168...' }")
    public ResponseEntity<ApiResponse<HotspotSessionResponse>> authenticate(@Valid @RequestBody VoucherAuthRequest request) {
        return ResponseFactory.success("Authenticated successfully", sessionService.authenticateVoucher(request));
    }

    @PostMapping("/provision/{deviceId}")
    @Operation(summary = "Provision MikroTik Gateway", description = "Automates MikroTik configuration for Hotspot: Walled Garden, and Hotspot Server activation.")
    public ResponseEntity<ApiResponse<Void>> provision(@PathVariable Long deviceId, @RequestParam(required = false, defaultValue = "http://184.168.21.114:24/hotspot") String portalUrl) {
        sessionService.provisionGateway(deviceId, portalUrl);
        return ResponseFactory.success("MikroTik provisioned successfully", null);
    }

    @GetMapping("/status/{voucherCode}")
    @Operation(summary = "Check session status", description = "Verify if a voucher has an active session and when it expires.")
    public ResponseEntity<ApiResponse<List<HotspotSessionResponse>>> getStatus(@PathVariable String voucherCode) {
        List<HotspotSessionResponse> sessions = sessionService.getSessionsByVoucher(voucherCode);
        return ResponseFactory.success("Status retrieved", sessions);
    }

    @GetMapping("/active-users")
    @Operation(summary = "Real-time active hotspot users", description = "Returns total active users and per-voucher counts from MikroTik.")
    public ResponseEntity<ApiResponse<ActiveUsersResponse>> getActiveUsers() {
        return ResponseFactory.success("Active users retrieved", sessionService.getActiveUsers());
    }

    @GetMapping("/payment-status/{paymentId}")
    @Operation(summary = "Poll M-Pesa payment status", description = "Returns voucher code when payment succeeds.")
    public ResponseEntity<ApiResponse<PaymentStatusResponse>> getPaymentStatus(@PathVariable Integer paymentId) {
        return ResponseFactory.success("Payment status retrieved", sessionService.getPaymentStatus(paymentId));
    }
}
