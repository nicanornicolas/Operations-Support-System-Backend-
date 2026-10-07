package com.ikonex.ibs_api.finance.reconciliation.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.reconciliation.dto.ReconciliationDayResponse;
import com.ikonex.ibs_api.finance.reconciliation.service.ReconciliationDayService;
import com.ikonex.ibs_api.paymentintegration.service.DarajaReconciliationService;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/finance/reconciliation")
@RequiredArgsConstructor
@Tag(name = "Reconciliation", description = "A day of M-Pesa money told as outcomes, with the items that need action")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class ReconciliationDayController {

    private final ReconciliationDayService reconciliationDayService;
    private final DarajaReconciliationService darajaReconciliationService;
    private final ScopedQueryService scopedQueryService;
    private final AuditLogService auditLogService;

    @GetMapping("/day")
    @RequiresPermission(menu = "FINANCE")
    @Operation(summary = "Money received, customers connected and what needs attention for one "
            + "Africa/Nairobi day, plus the Safaricom cross-check status")
    public ResponseEntity<ApiResponse<ReconciliationDayResponse>> day(
            @Parameter(description = "Africa/Nairobi calendar date, e.g. 2026-09-27")
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Parameter(description = "SYSADMIN may choose; other roles are pinned to their company")
            @RequestParam(required = false) String companyId) {
        return ResponseFactory.success("Reconciliation retrieved successfully",
                reconciliationDayService.day(date, companyId));
    }

    @PostMapping("/post-to-ledger")
    @RequiresPermission(menu = "FINANCE", action = Action.EDIT)
    @Operation(summary = "Book a confirmed M-Pesa payment whose revenue never reached the ledger "
            + "(idempotent; no-op when already posted)")
    public ResponseEntity<ApiResponse<Map<String, Object>>> postToLedger(@RequestParam UUID paymentId) {
        String company = scopedQueryService.resolveRequestedCompanyScope(null);
        String actor = SecurityUtils.getCurrentUsername();
        Map<String, Object> result = darajaReconciliationService.postPaymentToLedger(paymentId, company, actor);
        auditLogService.log(actor, AuditModules.FINANCE, "RECONCILIATION_POST_TO_LEDGER", AuditModules.Action.POST,
                "Post payment " + paymentId + " to ledger — posted=" + result.get("posted"),
                "/api/v1/finance/reconciliation/post-to-ledger", true);
        return ResponseFactory.success(String.valueOf(result.get("message")), result);
    }
}
