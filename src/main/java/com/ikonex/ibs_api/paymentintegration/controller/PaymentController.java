package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.paymentintegration.dto.ReconciliationEntryDto;
import com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry;
import com.ikonex.ibs_api.paymentintegration.entity.MpesaTransactionStatusAudit;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaReconciliationEntryRepository;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaTransactionStatusAuditRepository;
import com.ikonex.ibs_api.paymentintegration.service.DarajaReconciliationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RequiresPermission(menu = "MENU-FINANCE-RECONCILIATION")
@RestController
@RequestMapping("/api/v1/payments/mpesa")
@RequiredArgsConstructor
public class PaymentController {
    private final DarajaReconciliationService darajaReconciliationService;
    private final com.ikonex.ibs_api.paymentintegration.service.DarajaPullReconciliationService darajaPullReconciliationService;
    private final MpesaTransactionStatusAuditRepository auditRepository;
    private final MpesaReconciliationEntryRepository reconciliationRepository;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAccess companyAccess;
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;

    /**
     * Asks M-Pesa for the state of one transaction and returns the stored answers for it.
     * Staff only, and only for a payment of the caller's company: the answers carry the
     * payer's phone number. A reference that matches no payment is for SYSADMIN alone.
     */
    @PostMapping("/status")
    // Asking M-Pesa what happened to one payment changes nothing: it is a "view" of the
    // reconciliation screen, so customer care keeps it without being able to trigger or force-post.
    @RequiresPermission(menu = "MENU-FINANCE-RECONCILIATION", action = com.ikonex.ibs_api.security.permission.Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public Map<String, Object> queryStatus(@Valid @RequestBody MpesaStatusRequest request) {
        java.util.UUID company = jdbcTemplate.query("SELECT app.tenant_for_payment_reference(?, ?)",
                rs -> rs.next() ? rs.getObject(1, java.util.UUID.class) : null,
                request.checkoutRequestId(), request.receiptNo());
        if (company != null) {
            companyAccess.requireTenantOrNotFound(company, "Payment not found");
        } else if (!com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()) {
            throw new com.ikonex.ibs_api.common.exception.ApiException("Payment not found",
                    org.springframework.http.HttpStatus.NOT_FOUND);
        }
        var status = darajaReconciliationService.queryTransactionStatus(request.checkoutRequestId(), request.receiptNo());
        List<MpesaTransactionStatusAudit> auditTrail =
                auditRepository.findByReceiptNoOrCheckoutRequestIdOrderByCreatedAtDesc(request.receiptNo(), request.checkoutRequestId());
        return Map.of("status", status, "auditTrail", auditTrail);
    }

    @GetMapping("/reconciliation")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public Map<String, Object> getReconciliation(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        // the caller's company only; a SYSADMIN on "all companies" sees every company
        String company = scopedQueryService.resolveEffectiveCompanyScope(null);
        List<MpesaReconciliationEntry> entries = company == null
                ? reconciliationRepository.findByReconciliationDate(date)
                : reconciliationRepository.findByReconciliationDateAndCompanyId(date, company);
        return Map.of(
                "date", date,
                "entries", entries.stream().map(ReconciliationEntryDto::from).toList(),
                "summary", entries.stream().collect(java.util.stream.Collectors.groupingBy(MpesaReconciliationEntry::getOutcome, java.util.stream.Collectors.counting()))
        );
    }

    /**
     * A6 — Force-post a skipped receipt to the general ledger.
     * Bare {@code Map} payload (same convention as the trigger/sweep and the
     * reconciliation GET): {@code { entry, summary, posted }}.
     */
    @PostMapping("/reconciliation/force-post")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public Map<String, Object> forcePost(
            @RequestParam String receiptNo,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        String actor = "USER";
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getName() != null && !authentication.getName().isBlank()) {
            actor = authentication.getName();
        }
        return darajaReconciliationService.forcePostReceipt(date, receiptNo, actor);
    }

    @com.ikonex.ibs_api.platform.tenancy.PlatformWrite("With no company selected this reconciles every company in turn, each under its own company")
    @PostMapping("/reconciliation/trigger")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    public DarajaReconciliationService.ReconciliationSummary triggerReconciliation(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return darajaPullReconciliationService.reconcileDayForCaller(date);
    }

    public record MpesaStatusRequest(String checkoutRequestId, String receiptNo) {
        @AssertTrue(message = "checkoutRequestId or receiptNo is required")
        public boolean isValid() {
            return (checkoutRequestId != null && !checkoutRequestId.isBlank())
                    || (receiptNo != null && !receiptNo.isBlank());
        }
    }
}
