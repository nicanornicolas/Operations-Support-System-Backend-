package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.paymentintegration.service.DarajaPullRegistrationService;
import com.ikonex.ibs_api.paymentintegration.service.DarajaReconciliationService;
import com.ikonex.ibs_api.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

@RequiresPermission(menu = "MENU-FINANCE-RECONCILIATION")
@RestController
@RequestMapping("/api/v1/payments/mpesa/pull")
@RequiredArgsConstructor
@Tag(name = "M-Pesa Daraja Pull", description = "Manual trigger for the Daraja PullTransactions reconciliation and auto-heal sweep")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
public class MpesaPullTriggerController {

    private final DarajaReconciliationService darajaReconciliationService;
    private final DarajaPullRegistrationService darajaPullRegistrationService;
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;
    private final com.ikonex.ibs_api.paymentintegration.service.DarajaPullReconciliationService darajaPullReconciliationService;

    @com.ikonex.ibs_api.platform.tenancy.PlatformWrite("With no company selected this reconciles every company in turn, each under its own company")
    @PostMapping("/trigger")
    @Operation(summary = "Run the Daraja PullTransactions sweep for a target date (auto-heals orphaned intents best-effort)")
    public ResponseEntity<?> triggerPull(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDate) {
        LocalDate day = targetDate != null ? targetDate : BusinessTime.nowEat().toLocalDate();
        DarajaReconciliationService.ReconciliationSummary summary = darajaPullReconciliationService.reconcileDayForCaller(day);
        return ResponseFactory.success("Daraja PullTransactions sweep completed", Map.of(
                "targetDate", day,
                "healedCount", summary.autoHealedCount(),
                "summary", summary
        ));
    }

    /**
     * Manual retry for a shortcode whose automatic registration failed. Returns 200 with
     * the recorded outcome either way: FAILED is a reportable state, not an HTTP error,
     * and the caller needs the body to see which it was. Only a missing payment account
     * is a 404.
     */
    @com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Payment accounts are administered by the platform; the account is checked against the caller")
    @PostMapping("/register/{paymentAccountId}")
    @Operation(summary = "Register a payment account's shortcode for Daraja Transaction Pull; the nominated number is taken from the account unless one is given. Calling it again confirms a registration")
    public ResponseEntity<?> registerPull(@PathVariable UUID paymentAccountId,
                                          @RequestParam(required = false) String nominatedNumber) {
        String actor = SecurityUtils.getCurrentUsername();
        DarajaPullRegistrationService.RegistrationResult result =
                darajaPullRegistrationService.registerWithinCompany(paymentAccountId, actor,
                        scopedQueryService.resolveEffectiveCompanyScope(null), nominatedNumber);
        if (DarajaPullRegistrationService.STATUS_SKIPPED.equals(result.status())) {
            // nothing was sent: the caller has to supply the nominated number
            throw new com.ikonex.ibs_api.common.exception.ApiException(result.detail(), HttpStatus.BAD_REQUEST);
        }
        if (DarajaPullRegistrationService.STATUS_FAILED.equals(result.status())
                && result.shortCode() == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("paymentAccountId", paymentAccountId, "detail", result.detail()));
        }
        return ResponseFactory.success("Daraja Pull registration attempted", Map.of(
                "paymentAccountId", paymentAccountId,
                "status", result.status(),
                "shortCode", String.valueOf(result.shortCode()),
                "succeeded", result.succeeded(),
                "detail", String.valueOf(result.detail())
        ));
    }
}