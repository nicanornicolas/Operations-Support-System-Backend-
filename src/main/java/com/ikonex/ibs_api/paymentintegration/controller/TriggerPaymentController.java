package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentRequest;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentResponse;
import com.ikonex.ibs_api.paymentintegration.service.TriggerPaymentService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
@Tag(name = "Payment Integration", description = "Trigger and manage M-Pesa payments")
public class TriggerPaymentController {

    private final TriggerPaymentService triggerPaymentService;

    // ── POST: Trigger STK Push ────────────────────────────────────────────────
    @Operation(summary = "Trigger M-Pesa STK Push payment for a package",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/trigger")
    public ResponseEntity<ApiResponse<TriggerPaymentResponse>> triggerPayment(
            @Valid @RequestBody TriggerPaymentRequest request) {

        return ResponseEntity.status(HttpStatus.CREATED).body(
                ApiResponse.<TriggerPaymentResponse>builder()
                        .status(201)
                        .success(true)
                        .message("STK Push sent to " + request.getCustomerNumber() + ". Please enter your M-Pesa PIN.")
                        .data(triggerPaymentService.triggerPayment(request))
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    // ── GET: All payments with optional filters ───────────────────────────────
    @Operation(
        summary = "Get all payments with optional filters",
        security = @SecurityRequirement(name = "bearerAuth"),
        parameters = {
            @Parameter(name = "paymentmode",   description = "Filter by payment mode e.g. mpesa (optional)"),
            @Parameter(name = "issuccessfull", description = "Filter by success true/false (optional)")
        }
    )
    @GetMapping
    public ResponseEntity<ApiResponse<List<TriggerPaymentResponse>>> getPayments(
            @RequestParam(required = false) String paymentmode,
            @RequestParam(required = false) Boolean issuccessfull) {

        List<TriggerPaymentResponse> results =
                triggerPaymentService.getPayments(paymentmode, issuccessfull);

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

    // ── POST: M-Pesa Callback (called by Safaricom) ───────────────────────────
    // NOTE: This endpoint must be PUBLIC (no auth) so Safaricom can reach it
    // Make sure to whitelist it in your Spring Security config
    @Operation(summary = "M-Pesa payment callback from Safaricom (no auth required)")
    @PostMapping("/mpesa/callback")
    public ResponseEntity<String> mpesaCallback(@RequestBody MpesaCallbackDto callbackDto) {
        log.info("M-Pesa callback received");
        triggerPaymentService.handleCallback(callbackDto);
        return ResponseEntity.ok("OK");
    }
}