package com.ikonex.ibs_api.domain.investor.controller;

import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AgreementRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AgreementUpdateRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AgreementView;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AssignRouterRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AssignmentView;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.BillingRunResult;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.CompanyLinkRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.EndAssignmentRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.InvestorDetail;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.InvestorParty;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.InvestorRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.InvestorSummary;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.RulesRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.RunBillingRequest;
import com.ikonex.ibs_api.domain.investor.scheduler.InvestorBillingScheduler;
import com.ikonex.ibs_api.domain.investor.service.InvestorRegistryService;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.platform.tenancy.PlatformWrite;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

/**
 * Setting an investor up: register, company link, agreements and rules, router ownership.
 * The investor's own read-only screens are served by {@link InvestorController}.
 *
 * <p>SYSADMIN does everything here. A company admin (01) may read the investors linked to
 * their company and assign or release their company's routers; nothing else.</p>
 */
@RestController
@RequestMapping("/api/v1/investors")
@RequiredArgsConstructor
public class InvestorRegistryController {

    private final InvestorRegistryService registry;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyWork companyWork;
    private final InvestorBillingScheduler billingScheduler;
    private final CompanyAssignment companyAssignment;
    private final TenantRegistry tenantRegistry;
    private final com.ikonex.ibs_api.domain.investor.service.InvestorPortfolioService portfolioService;
    private final com.ikonex.ibs_api.domain.investor.service.InvestorMessageService messageService;
    private final com.ikonex.ibs_api.domain.investor.service.InvestorInvoiceService invoiceService;

    /** A paybill invoice: one agreement, or every one that owes (null); by email and/or text. */
    public record InvoiceRequest(UUID agreementId, Boolean email, Boolean sms) {
    }
    private final com.ikonex.ibs_api.domain.investor.service.InvestorStatementPdfService statementPdf;

    /** A message to investors: email and/or text. {@code companyCode}: whose SMS account carries the texts. */
    public record MessageRequest(String subject, String body, String smsText, Boolean email, Boolean sms,
                                 String companyCode) {
        com.ikonex.ibs_api.domain.investor.service.InvestorMessageService.Message message() {
            return new com.ikonex.ibs_api.domain.investor.service.InvestorMessageService.Message(subject, body, smsText,
                    Boolean.TRUE.equals(email), Boolean.TRUE.equals(sms));
        }

        /** The company named, else the one selected in the top bar, else none (the investor's own). */
        String company() {
            if (companyCode != null && !companyCode.isBlank()) {
                return companyCode.trim();
            }
            String selected = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
            return selected == null || selected.isBlank() ? null : selected.trim();
        }
    }

    // ---- register ----

    @GetMapping
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<ApiResponse<List<InvestorSummary>>> list(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String month) {
        return ok(registry.listInvestors(parseMonth(month)));
    }

    /** The months that have statements, newest first: the choices of the list's month picker. */
    @GetMapping("/statement-months")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<ApiResponse<List<String>>> statementMonths() {
        return ok(registry.statementMonths());
    }

    private static java.time.YearMonth parseMonth(String month) {
        if (month == null || month.isBlank()) {
            return null;
        }
        try {
            return java.time.YearMonth.parse(month.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw new com.ikonex.ibs_api.common.exception.ApiException("Give the month as YYYY-MM, for example 2026-10.",
                    org.springframework.http.HttpStatus.BAD_REQUEST);
        }
    }

    /** The picker on the staff-account form (link an account to an investor). */
    @GetMapping("/parties")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<List<InvestorParty>>> parties() {
        // every company's investors and accounts: read in platform scope whatever is selected
        return ok(companyWork.callUnder(null, "investors:parties", registry::listParties));
    }

    @GetMapping("/{investorId}")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<ApiResponse<InvestorDetail>> get(@PathVariable UUID investorId) {
        return ok(registry.getInvestor(investorId));
    }

    /**
     * One investor's month, as their own page shows it, for the administrators: a SYSADMIN
     * sees every company (or the one selected), a company admin only their own company's part
     * of an investor linked to it. Login accounts are listed to a SYSADMIN only.
     */
    @GetMapping("/{investorId}/portfolio")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<ApiResponse<com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio>> portfolio(
            @PathVariable UUID investorId, @RequestParam(required = false) String period) {
        UUID tenant = registry.portfolioScope(investorId);
        return ok(portfolioService.portfolio(investorId, tenant, InvestorController.parsePeriod(period),
                com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()));
    }

    @PostMapping
    @RequiresPermission(menu = "nav-finance_investors", action = Action.CREATE)
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite("The investor register belongs to the platform: one investor may work with several companies.")
    public ResponseEntity<ApiResponse<InvestorDetail>> create(@Valid @RequestBody InvestorRequest request) {
        return created(registry.createInvestor(request));
    }

    @PutMapping("/{investorId}")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.EDIT)
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite("The investor register belongs to the platform: one investor may work with several companies.")
    public ResponseEntity<ApiResponse<InvestorDetail>> update(@PathVariable UUID investorId,
                                                 @Valid @RequestBody InvestorRequest request) {
        return ok(registry.updateInvestor(investorId, request));
    }

    /** Only an investor with no history; one with history is retired instead. */
    @DeleteMapping("/{investorId}")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.DELETE)
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite("The investor register belongs to the platform: one investor may work with several companies.")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable UUID investorId) {
        registry.deleteInvestor(investorId);
        return ok(null);
    }

    // ---- company link (a company record: needs the company selected) ----

    @PostMapping("/{investorId}/companies")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.CREATE)
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<InvestorDetail>> linkCompany(@PathVariable UUID investorId,
                                                      @RequestBody(required = false) CompanyLinkRequest request) {
        return ok(registry.linkCompany(investorId, request == null ? null : request.companyCode()));
    }

    @DeleteMapping("/{investorId}/companies/{companyCode}")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.DELETE)
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<InvestorDetail>> unlinkCompany(@PathVariable UUID investorId,
                                                        @PathVariable String companyCode) {
        return ok(registry.unlinkCompany(investorId, companyCode));
    }

    // ---- agreements and their charge rules ----

    @PostMapping("/{investorId}/agreements")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.CREATE)
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<AgreementView>> createAgreement(@PathVariable UUID investorId,
                                                         @Valid @RequestBody AgreementRequest request) {
        return created(registry.createAgreement(investorId, request));
    }

    @PutMapping("/agreements/{agreementId}")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.EDIT)
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<AgreementView>> updateAgreement(@PathVariable UUID agreementId,
                                                         @Valid @RequestBody AgreementUpdateRequest request) {
        return ok(registry.updateAgreement(agreementId, request));
    }

    @PutMapping("/agreements/{agreementId}/rules")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.EDIT)
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<AgreementView>> replaceRules(@PathVariable UUID agreementId,
                                                      @Valid @RequestBody RulesRequest request) {
        return ok(registry.replaceRules(agreementId, request.rules()));
    }

    // ---- router ownership ----

    @GetMapping("/router-assignments")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<ApiResponse<List<AssignmentView>>> assignments(@RequestParam(required = false) Long routerId,
                                                            @RequestParam(required = false) UUID investorId,
                                                            @RequestParam(defaultValue = "false") boolean currentOnly) {
        return ok(registry.listAssignments(routerId, investorId, currentOnly));
    }

    @PostMapping("/router-assignments")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.CREATE)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<ApiResponse<AssignmentView>> assignRouter(@Valid @RequestBody AssignRouterRequest request) {
        return created(registry.assignRouter(request));
    }

    @PostMapping("/router-assignments/{assignmentId}/end")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.EDIT)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<ApiResponse<AssignmentView>> endAssignment(@PathVariable UUID assignmentId,
                                                        @RequestBody(required = false) EndAssignmentRequest request) {
        return ok(registry.endAssignment(assignmentId, request == null ? null : request.endDate()));
    }

    // ---- month-end statements on request, for the selected company ----

    @PostMapping("/billing/run")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.CREATE)
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<BillingRunResult>> runBilling(@Valid @RequestBody RunBillingRequest request) {
        YearMonth period;
        try {
            period = YearMonth.parse(request.period().trim());
        } catch (DateTimeParseException e) {
            throw new ApiException("period must look like 2026-10", HttpStatus.BAD_REQUEST);
        }
        if (!period.isBefore(YearMonth.now())) {
            throw new ApiException("Statements are made for a month that has ended.", HttpStatus.BAD_REQUEST);
        }
        UUID company = tenantRegistry.getId(companyAssignment.resolveForNewRecord(null));
        int[] result = billingScheduler.runForCompany(company, period);
        return ok(new BillingRunResult(period.toString(), result[0], result[1]));
    }

    // ---- messages to investors (SYSADMIN) ----

    @PostMapping("/{investorId}/messages")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.CREATE)
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite("An investor belongs to the platform; texts go under the company named or the investor's own.")
    public ResponseEntity<ApiResponse<com.ikonex.ibs_api.domain.investor.service.InvestorMessageService.SendResult>> message(
            @PathVariable UUID investorId, @RequestBody MessageRequest request) {
        return created(messageService.sendToInvestor(investorId, request.company(), request.message()));
    }

    /** Every active investor linked to the company named, or to the one selected in the top bar. */
    @PostMapping("/messages")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.CREATE)
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite("An investor belongs to the platform; texts go under the company whose investors are written to.")
    public ResponseEntity<ApiResponse<com.ikonex.ibs_api.domain.investor.service.InvestorMessageService.SendResult>> messageAll(
            @RequestBody MessageRequest request) {
        return created(messageService.sendToCompanyInvestors(request.company(), request.message()));
    }

    /**
     * An invoice for paying straight into the platform's account: what is owed and what to
     * enter on M-Pesa (paybill, account = agreement code) or the bank transfer. The M-Pesa
     * prompt is POST /api/v1/platform-fees/pay.
     */
    @PostMapping("/{investorId}/invoice")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.CREATE)
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite("An investor belongs to the platform; texts go under the owing agreement's company.")
    public ResponseEntity<ApiResponse<com.ikonex.ibs_api.domain.investor.service.InvestorMessageService.SendResult>> invoice(
            @PathVariable UUID investorId, @RequestBody InvoiceRequest request) {
        boolean email = request == null || request.email() == null || request.email();
        boolean sms = request != null && Boolean.TRUE.equals(request.sms());
        return created(invoiceService.sendPaybillInvoice(investorId, request == null ? null : request.agreementId(), email, sms));
    }

    @GetMapping("/{investorId}/messages")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<List<com.ikonex.ibs_api.domain.investor.service.InvestorMessageService.Sent>>> messages(
            @PathVariable UUID investorId) {
        return ok(messageService.history(investorId));
    }

    // ---- month-end statement as a PDF: SYSADMIN any, company admin their company's ----

    @GetMapping("/statements/{statementId}/pdf")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<byte[]> statementPdf(@PathVariable UUID statementId) {
        var viewer = com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()
                ? com.ikonex.ibs_api.domain.investor.service.InvestorStatementPdfService.Viewer.platform()
                : new com.ikonex.ibs_api.domain.investor.service.InvestorStatementPdfService.Viewer(null,
                        tenantRegistry.getId(companyAssignment.resolveForNewRecord(null)));
        return pdf(statementPdf.pdf(statementId, viewer));
    }

    static ResponseEntity<byte[]> pdf(com.ikonex.ibs_api.domain.investor.service.InvestorStatementPdfService.Pdf pdf) {
        return ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + pdf.fileName() + "\"")
                .body(pdf.bytes());
    }

    private static <T> ResponseEntity<ApiResponse<T>> ok(T data) {
        return ResponseEntity.ok(envelope(200, data));
    }

    private static <T> ResponseEntity<ApiResponse<T>> created(T data) {
        return ResponseEntity.status(HttpStatus.CREATED).body(envelope(201, data));
    }

    private static <T> ApiResponse<T> envelope(int status, T data) {
        return ApiResponse.<T>builder().status(status).success(true).message("OK").data(data)
                .timestamp(LocalDateTime.now()).build();
    }
}
