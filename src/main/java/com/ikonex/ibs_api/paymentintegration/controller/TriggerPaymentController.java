package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentRequest;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentResponse;
import com.ikonex.ibs_api.paymentintegration.service.TriggerPaymentService;
import com.ikonex.ibs_api.paymentintegration.service.UnifiedPaymentCallbackService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
@Tag(name = "Payment Integration", description = "Trigger and manage M-Pesa payments")
public class TriggerPaymentController {

    private final TriggerPaymentService triggerPaymentService;
    private final UnifiedPaymentCallbackService unifiedPaymentCallbackService;
    private final AuditLogService auditLogService;

  
    @Operation(summary = "Trigger a generic, non-device M-Pesa STK Push payment")
    @PostMapping("/trigger")
    public ResponseEntity<ApiResponse<TriggerPaymentResponse>> triggerPayment(
            @Valid @RequestBody TriggerPaymentRequest request) {

        TriggerPaymentResponse response = triggerPaymentService.triggerPayment(request);

        auditLogService.log(
                request.getCustomerNumber(),
                AuditModules.PAYMENT_INTEGRATION,
                AuditModules.Sub.PAYMENT_INITIATE,
                AuditModules.Action.POST,
                "STK Push triggered for customer number: " + request.getCustomerNumber(),
                "/api/payments/trigger",
                true
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(
                ApiResponse.<TriggerPaymentResponse>builder()
                        .status(201)
                        .success(true)
                        .message("STK Push sent to " + request.getCustomerNumber() + ". Please enter your M-Pesa PIN.")
                        .data(response)
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    @Operation(
        summary = "Get all payments with optional filters",
        parameters = {
            @Parameter(name = "paymentmode",   description = "Filter by payment mode e.g. mpesa (optional)"),
            @Parameter(name = "issuccessfull", description = "Filter by success true/false (optional)")
        }
    )
    @GetMapping
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    public ResponseEntity<ApiResponse<List<TriggerPaymentResponse>>> getPayments(
            @RequestParam(required = false) String paymentmode,
            @RequestParam(required = false) Boolean issuccessfull) {

        List<TriggerPaymentResponse> results =
                triggerPaymentService.getPayments(paymentmode, issuccessfull);

        auditLogService.log(
                "anonymous",
                AuditModules.PAYMENT_INTEGRATION,
                AuditModules.Sub.PAYMENT_STATUS,
                AuditModules.Action.GET,
                "Fetched payments — mode: " + paymentmode + ", successful: " + issuccessfull
                        + " (" + results.size() + " records)",
                "/api/payments",
                true
        );

        return ResponseEntity.ok(
                ApiResponse.<List<TriggerPaymentResponse>>builder()
                        .status(200)
                        .success(true)
                        .message(results.isEmpty() ? "No payments found"
                                : "Payments loaded (" + results.size() + " records)")
                        .data(results)
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    @Operation(summary = "Retry RADIUS provisioning for a paid hotspot payment")
    @PostMapping("/hotspot/{paymentId}/retry-provision")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    public ResponseEntity<ApiResponse<Void>> retryHotspotProvisioning(@PathVariable UUID paymentId) {
        unifiedPaymentCallbackService.retryHotspotProvisioning(paymentId);
        auditLogService.log(
                "OPERATOR",
                AuditModules.PAYMENT_INTEGRATION,
                AuditModules.Sub.PAYMENT_CALLBACK,
                AuditModules.Action.POST,
                "Retried hotspot RADIUS provisioning for paid payment " + paymentId,
                "/api/v1/payments/hotspot/" + paymentId + "/retry-provision",
                true
        );
        return ResponseEntity.ok(ApiResponse.<Void>builder()
                .status(200).success(true).message("Hotspot provisioning retried successfully")
                .timestamp(LocalDateTime.now()).build());
    }

  
    @Operation(summary = "M-Pesa payment callback from Safaricom (no auth required)")
    @PostMapping("/mpesa/callback")
    public ResponseEntity<String> mpesaCallback(@RequestBody MpesaCallbackDto callbackDto) {
        log.info("M-Pesa callback received on unified endpoint");
        unifiedPaymentCallbackService.processCallback(callbackDto);

        auditLogService.log(
                "SAFARICOM",
                AuditModules.PAYMENT_INTEGRATION,
                AuditModules.Sub.PAYMENT_CALLBACK,
                AuditModules.Action.POST,
                "M-Pesa callback received from Safaricom",
                "/api/payments/mpesa/callback",
                true
        );
        return ResponseEntity.ok("OK");
    }
}
