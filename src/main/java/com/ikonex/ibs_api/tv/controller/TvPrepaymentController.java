package com.ikonex.ibs_api.tv.controller;

import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.tv.dto.TvDeviceVerifyRequest;
import com.ikonex.ibs_api.tv.dto.TvDeviceVerifyResponse;
import com.ikonex.ibs_api.tv.dto.TvPackageOption;
import com.ikonex.ibs_api.tv.dto.TvPaymentInitiateRequest;
import com.ikonex.ibs_api.tv.dto.TvPaymentInitiateResponse;
import com.ikonex.ibs_api.tv.dto.TvPaymentStatusResponse;
import com.ikonex.ibs_api.tv.service.TvPrepaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/tv")
@RequiredArgsConstructor
@Tag(name = "TV Prepayment", description = "TV device verification, packages, and pre-payment endpoints")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03','CUSTOMER','05')")
public class TvPrepaymentController {

    private final TvPrepaymentService tvPrepaymentService;

    @PostMapping("/devices/verify")
    @Operation(summary = "Verify TV device payment eligibility")
    @ApiResponse(responseCode = "200", description = "TV device verification result",
            content = @Content(schema = @Schema(implementation = TvDeviceVerifyResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TvDeviceVerifyResponse>> verifyDevice(
            @Valid @RequestBody TvDeviceVerifyRequest request) {
        return ResponseFactory.success("TV device verification completed", tvPrepaymentService.verify(request));
    }

    @GetMapping("/packages/eligible")
    @Operation(summary = "List TV packages eligible for a device")
    @ApiResponse(responseCode = "200", description = "TV-only eligible package list")
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<List<TvPackageOption>>> getEligiblePackages(
            @RequestParam(required = false) String companyCode,
            @RequestParam(required = false) String stationId,
            @RequestParam(required = false) String macAddress) {
        return ResponseFactory.success("TV packages loaded", tvPrepaymentService.eligiblePackages(companyCode, stationId, macAddress));
    }

    @PostMapping("/payments/initiate")
    @Operation(summary = "Initiate a TV package pre-payment")
    @ApiResponse(responseCode = "201", description = "TV prepayment intent accepted and STK triggered",
            content = @Content(schema = @Schema(implementation = TvPaymentInitiateResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TvPaymentInitiateResponse>> initiatePayment(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TvPaymentInitiateRequest request) {
        return ResponseFactory.created("TV payment initiated", tvPrepaymentService.initiate(request, idempotencyKey));
    }

    @GetMapping("/payments/{transactionRef}/status")
    @Operation(summary = "Get TV payment and provisioning status")
    @ApiResponse(responseCode = "200", description = "TV payment and entitlement status",
            content = @Content(schema = @Schema(implementation = TvPaymentStatusResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<TvPaymentStatusResponse>> getPaymentStatus(
            @PathVariable String transactionRef) {
        return ResponseFactory.success("TV payment status loaded", tvPrepaymentService.status(transactionRef));
    }
}
