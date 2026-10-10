package com.ikonex.ibs_api.customer.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.customer.dto.AssignPackageRequest;
import com.ikonex.ibs_api.customer.dto.PppoeAccountRequest;
import com.ikonex.ibs_api.customer.dto.PppoeAccountResponse;
import com.ikonex.ibs_api.customer.dto.PppoePackagePatchRequest;
import com.ikonex.ibs_api.customer.dto.PppoePackageRequest;
import com.ikonex.ibs_api.customer.dto.PppoePackageResponse;
import com.ikonex.ibs_api.customer.dto.PppoePaymentRequest;
import com.ikonex.ibs_api.customer.dto.PppoePaymentStatusResponse;
import com.ikonex.ibs_api.customer.dto.PppoeStkPushResponse;
import com.ikonex.ibs_api.customer.dto.PppoeSubscriptionResponse;
import com.ikonex.ibs_api.customer.dto.RadiusAuthRequest;
import com.ikonex.ibs_api.customer.dto.RadiusAuthResponse;
import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.customer.service.PppoeAccountService;
import com.ikonex.ibs_api.customer.service.PppoePackageService;
import com.ikonex.ibs_api.customer.service.RadiusService;
import com.ikonex.ibs_api.customer.service.SubscriptionService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.security.permission.RequiresPermission;

import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/pppoe")
@RequiredArgsConstructor
public class PppoeController {
    private final PppoeAccountService pppoeAccountService;
    private final com.ikonex.ibs_api.paymentintegration.service.PaymentCallbackGateway paymentCallbackGateway;
    private final com.ikonex.ibs_api.radius.service.RadiusTenantResolver radiusTenantResolver;
    private final SubscriptionService subscriptionService;
    private final PaymentService paymentService;
    private final RadiusService radiusService;
    private final PppoePackageService pppoePackageService;

    // Packages
    @Tag(name = "PPPoE Packages")
    @Operation(summary = "Create PPPoE package", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @PostMapping("/packages")
    public ResponseEntity<ApiResponse<PppoePackageResponse>> createPackage(@Valid @RequestBody PppoePackageRequest request) {
        PppoePackageResponse response = pppoePackageService.createPackage(request);
        return ResponseFactory.success("PPPoE package created successfully", response);
    }

    @Tag(name = "PPPoE Packages")
    @Operation(summary = "Get all PPPoE packages", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @GetMapping("/packages")
    public ResponseEntity<ApiResponse<List<PppoePackageResponse>>> getAllPackages() {
        List<PppoePackageResponse> responses = pppoePackageService.getAllPackages();
        return ResponseFactory.success("PPPoE packages fetched successfully", responses);
    }

    @Tag(name = "PPPoE Packages")
    @Operation(summary = "Get PPPoE package by ID", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @GetMapping("/packages/{id}")
    public ResponseEntity<ApiResponse<PppoePackageResponse>> getPackageById(@PathVariable UUID id) {
        PppoePackageResponse response = pppoePackageService.getPackageById(id);
        return ResponseFactory.success("PPPoE package fetched successfully", response);
    }

    @Tag(name = "PPPoE Packages")
    @Operation(summary = "Update or deactivate PPPoE package", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE", action = Action.EDIT)
    @PatchMapping("/packages/{id}")
    public ResponseEntity<ApiResponse<PppoePackageResponse>> updatePackage(@PathVariable UUID id,
                                                                           @RequestBody PppoePackagePatchRequest request) {
        PppoePackageResponse response = pppoePackageService.updatePackage(id, request);
        return ResponseFactory.success("PPPoE package updated successfully", response);
    }

    // Accounts
    @Tag(name = "PPPoE Accounts")
    @Operation(summary = "Create PPPoE account", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @PostMapping("/accounts")
    public ResponseEntity<ApiResponse<PppoeAccountResponse>> createAccount(@RequestBody PppoeAccountRequest request) {
        PppoeAccountResponse response = pppoeAccountService.createAccount(request);
        return ResponseFactory.success("PPPoE account created successfully", response);
    }

    @Tag(name = "PPPoE Accounts")
    @Operation(summary = "Get PPPoE account by ID", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @GetMapping("/accounts/{id}")
    public ResponseEntity<ApiResponse<PppoeAccountResponse>> getAccountById(@PathVariable UUID id) {
        PppoeAccountResponse response = pppoeAccountService.getAccountById(id);
        return ResponseFactory.success("PPPoE account fetched successfully", response);
    }

    @Tag(name = "PPPoE Accounts")
    @Operation(summary = "Get PPPoE accounts by customer ID", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @GetMapping("/accounts/customer/{customerId}")
    public ResponseEntity<ApiResponse<List<PppoeAccountResponse>>> getAccountsByCustomerId(@PathVariable UUID customerId) {
        List<PppoeAccountResponse> responses = pppoeAccountService.getAccountsByCustomerId(customerId);
        return ResponseFactory.success("PPPoE accounts fetched successfully", responses);
    }

    @Tag(name = "PPPoE Accounts")
    @Operation(summary = "Suspend PPPoE account", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @PatchMapping("/accounts/{id}/suspend")
    public ResponseEntity<ApiResponse<Void>> suspendAccount(@PathVariable UUID id) {
        pppoeAccountService.suspendAccount(id);
        return ResponseFactory.success("PPPoE account suspended successfully", null);
    }

    @Tag(name = "PPPoE Accounts")
    @Operation(summary = "Activate PPPoE account", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @PatchMapping("/accounts/{id}/activate")
    public ResponseEntity<ApiResponse<Void>> activateAccount(@PathVariable UUID id) {
        pppoeAccountService.activateAccount(id);
        return ResponseFactory.success("PPPoE account activated successfully", null);
    }

    // Subscriptions
    @Tag(name = "PPPoE Subscriptions")
    @Operation(summary = "Activate PPPoE subscription", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE", action = Action.EDIT)
    @PostMapping("/subscriptions/activate")
    public ResponseEntity<ApiResponse<Void>> assignPackage(@RequestBody AssignPackageRequest request) {
        subscriptionService.assignPackage(request);
        return ResponseFactory.success("Package assigned successfully", null);
    }

    @Tag(name = "PPPoE Subscriptions")
    @Operation(summary = "Renew PPPoE subscription", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE", action = Action.EDIT)
    @PostMapping("/subscriptions/renew")
    public ResponseEntity<ApiResponse<Void>> renewSubscription(
            @RequestParam UUID customerId,
            @RequestParam(required = false) UUID accountId) {
        subscriptionService.renewSubscription(customerId, accountId);
        return ResponseFactory.success("Subscription renewed successfully", null);
    }

    @Tag(name = "PPPoE Subscriptions")
    @Operation(summary = "Get PPPoE subscriptions by customer ID", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @GetMapping("/subscriptions/customer/{customerId}")
    public ResponseEntity<ApiResponse<List<PppoeSubscriptionResponse>>> getSubscriptionsByCustomerId(@PathVariable UUID customerId) {
        List<PppoeSubscriptionResponse> responses = subscriptionService.getSubscriptionsByCustomerId(customerId);
        return ResponseFactory.success("PPPoE subscriptions fetched successfully", responses);
    }

    // Payments
    @Tag(name = "PPPoE Payments")
    @Operation(summary = "Initiate M-Pesa STK Push", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @PostMapping("/payments/stk-push")
    public ResponseEntity<ApiResponse<PppoeStkPushResponse>> pay(@RequestBody PppoePaymentRequest request) {
        return ResponseFactory.success("Payment initiated successfully", paymentService.initiateStkPush(request));
    }

    @Tag(name = "PPPoE Payments")
    @Operation(summary = "Get PPPoE payment status by ID", security = @SecurityRequirement(name = "bearerAuth"))
    @RequiresPermission(menu = "PORTAL_PPPOE")
    @GetMapping("/payments/{id}")
    public ResponseEntity<ApiResponse<PppoePaymentStatusResponse>> getPaymentStatus(@PathVariable UUID id) {
        return ResponseFactory.success("PPPoE payment fetched successfully", paymentService.getPaymentStatus(id));
    }

    @Tag(name = "PPPoE Payments")
    @Operation(summary = "Process M-Pesa payment callback", security = {})
    @PublicEndpoint("M-Pesa PPPoE payment callback (IP/token gated in SecurityConfig)")
    @PostMapping("/payments/callback")
    public ResponseEntity<String> mpesaCallback(@RequestBody MpesaCallbackDto callbackDto) {
        paymentCallbackGateway.processPppoe(callbackDto);
        return ResponseEntity.ok("OK");
    }

    // RADIUS
    @Tag(name = "PPPoE RADIUS")
    @Operation(summary = "Process RADIUS authentication request", security = {})
    @PublicEndpoint("RADIUS authentication callback (X-Radius-Api-Key/IP gated in SecurityConfig)")
    @PostMapping("/radius/auth")
    public ResponseEntity<ApiResponse<RadiusAuthResponse>> radiusAuth(@RequestBody RadiusAuthRequest request) {
        // handled under the company of the router (else of the account) that the request names
        RadiusAuthResponse response = radiusTenantResolver.call(
                radiusTenantResolver.forPppoeAuth(request.getNasIpAddress(), request.getRouterIp(), request.getUsername()),
                "radius:auth", () -> radiusService.authenticate(request));
        return ResponseFactory.success("RADIUS authentication processed", response);
    }
}
