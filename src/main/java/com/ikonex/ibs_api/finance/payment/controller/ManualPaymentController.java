package com.ikonex.ibs_api.finance.payment.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.payment.dto.ManualPaymentRequest;
import com.ikonex.ibs_api.finance.payment.dto.ManualPaymentResponse;
import com.ikonex.ibs_api.finance.payment.service.ManualPaymentService;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.stepup.RequireStepUp;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
@Tag(name = "Manual Payments", description = "Record cash/bank payments for PPPoE customers")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class ManualPaymentController {

    private final ManualPaymentService manualPaymentService;
    private final AuditLogService auditLogService;

    @PostMapping("/manual")
    @RequiresPermission(menu = "FINANCE_TRANSACTIONS")
    @RequireStepUp
    @Operation(summary = "Record a manual cash/bank payment for a PPPoE customer")
    public ResponseEntity<ApiResponse<ManualPaymentResponse>> recordManualPayment(
            @RequestHeader(value = "Authorization", required = false) String token,
            @RequestBody ManualPaymentRequest request) {
        String operator = SecurityUtils.getCurrentUsername();
        ManualPaymentResponse response = manualPaymentService.recordManualPayment(request, operator);
        auditLogService.log(token, AuditModules.FINANCE, "MANUAL_PAYMENT", AuditModules.Action.POST,
                "Recorded manual payment " + response.getReferenceNumber() + " of " + response.getAmount(),
                "/api/v1/payments/manual");
        return ResponseFactory.created("Manual payment recorded successfully", response);
    }
}