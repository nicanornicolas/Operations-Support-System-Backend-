package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.AgreementBalance;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.CompanyStatus;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.Entry;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.PaymentRequest;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.Terms;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.platform.tenancy.PlatformWrite;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * System (maintenance) fees.
 * <ul>
 *   <li>System administrators: who owes what across companies, record payments, set terms.</li>
 *   <li>Company staff: their own company's terms, what is outstanding and by when.</li>
 *   <li>Investors: their own agreements only.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/platform-fees")
@RequiredArgsConstructor
public class PlatformFeeController {

    private static final String PLATFORM_BOOK =
            "The fee register is the platform's own book: it records what investors owe the platform across companies.";

    private final PlatformFeeService fees;
    private final PlatformLedgerService platformLedger;
    private final CompanyAgreementService companyAgreements;
    private final PlatformFeeCollectionService collection;
    private final PlatformFeeReminderService reminders;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyWork companyWork;
    private final CompanyAssignment companyAssignment;
    private final TenantRegistry tenantRegistry;

    /** Every agreement with its charges, payments, balance and standing. */
    @GetMapping("/balances")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<ApiResponse<List<AgreementBalance>>> balances() {
        return ResponseFactory.success("System fee balances", fees.balances(visibleTenantOrNull(), null));
    }

    @GetMapping("/agreements/{agreementId}/entries")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01')")
    public ResponseEntity<ApiResponse<List<Entry>>> entries(@PathVariable UUID agreementId) {
        requireVisible(agreementId, visibleTenantOrNull(), null);
        return ResponseFactory.success("System fee entries", fees.entries(agreementId));
    }

    /** The signed-in investor's own agreements: what they owe the platform and what they have paid. */
    @GetMapping("/mine")
    @RequiresPermission(menu = "MENU-FINANCE-INVESTOR", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','04')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> mine() {
        UUID investor = requireInvestorScope();
        List<Map<String, Object>> result = fees.balances(null, investor).stream()
                .map(b -> Map.<String, Object>of("balance", b, "entries", fees.entries(b.agreementId())))
                .toList();
        return ResponseFactory.success("Your system fees", result);
    }

    /** For the company's own screens (overview and expenses): terms, amount outstanding, dates, standing. */
    @GetMapping("/company-status")
    @RequiresPermission(menu = "nav-finance_expenses", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','01','02','03')")
    public ResponseEntity<ApiResponse<CompanyStatus>> companyStatus() {
        UUID tenant = tenantRegistry.getId(companyAssignment.resolveForNewRecord(null));
        return ResponseFactory.success("System fee status", fees.companyStatus(tenant));
    }

    @PostMapping("/payments")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.CREATE)
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite(PLATFORM_BOOK)
    public ResponseEntity<ApiResponse<AgreementBalance>> recordPayment(@RequestBody PaymentRequest request) {
        // the entry belongs to the agreement's company: written under it, whatever is selected
        UUID company = request == null || request.agreementId() == null ? null : fees.companyOfAgreement(request.agreementId());
        return ResponseFactory.success("Payment recorded", company == null
                ? fees.recordPayment(request)
                : companyWork.callUnder(company, "platform-fee:payment", () -> fees.recordPayment(request)));
    }

    // ------------------------------------------------------------------ collection

    /** Where the fee is paid, for whoever pays it. Empty until the platform has chosen an account. */
    @GetMapping("/receiving-account")
    @io.swagger.v3.oas.annotations.Operation(summary = "The account the system fee is paid into")
    @PreAuthorize("hasAnyRole('SYSADMIN','01','02','03','04')")
    public ResponseEntity<ApiResponse<PlatformFeeCollectionService.ReceivingAccount>> receivingAccount() {
        return ResponseFactory.success("System fee receiving account", collection.receivingAccount().orElse(null));
    }

    @GetMapping("/receiving-account/candidates")
    @io.swagger.v3.oas.annotations.Operation(summary = "Payment accounts the system fee could be paid into")
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<List<PlatformFeeCollectionService.Candidate>>> receivingAccountCandidates() {
        return ResponseFactory.success("Payment accounts", collection.candidates());
    }

    @PutMapping("/receiving-account")
    @io.swagger.v3.oas.annotations.Operation(summary = "Choose the account the system fee is paid into",
            description = "Any active paybill, till or bank account of any company, the platform's own included. "
                    + "Takes effect for the next prompt; nothing is redeployed.")
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite("The receiving account is the platform's own setting; no company chooses where its fee is paid.")
    public ResponseEntity<ApiResponse<PlatformFeeCollectionService.Candidate>> chooseReceivingAccount(
            @RequestBody Map<String, UUID> body) {
        return ResponseFactory.success("Receiving account set",
                collection.chooseReceivingAccount(body == null ? null : body.get("paymentAccountId")));
    }

    /** Sends an M-Pesa prompt for what is owed on one agreement; the payment records itself. */
    @PostMapping("/pay")
    @io.swagger.v3.oas.annotations.Operation(summary = "Pay the system fee now by M-Pesa prompt",
            description = "The investor pays their own agreement, the company admin the company's own agreement. "
                    + "The amount defaults to what is owed and cannot exceed it.")
    @PreAuthorize("hasAnyRole('SYSADMIN','01','04')")
    @PlatformWrite("A fee payment is written under the agreement's company, whichever company is selected.")
    public ResponseEntity<ApiResponse<PlatformFeeCollectionService.PromptStatus>> payNow(
            @RequestBody PlatformFeeCollectionService.PayNow request) {
        return ResponseFactory.success("Prompt sent", collection.payNow(request));
    }

    @GetMapping("/pay/{id}")
    @PreAuthorize("hasAnyRole('SYSADMIN','01','04')")
    public ResponseEntity<ApiResponse<PlatformFeeCollectionService.PromptStatus>> payStatus(@PathVariable UUID id) {
        return ResponseFactory.success("Payment status", collection.status(id));
    }

    @PostMapping("/mpesa/callback")
    @io.swagger.v3.oas.annotations.Operation(summary = "Safaricom's answer to a system fee prompt (no sign-in; source checked)")
    @PublicEndpoint("POST /api/v1/platform-fees/mpesa/callback — M-Pesa callback for system fee prompts (IP/token gated)")
    public ResponseEntity<String> mpesaCallback(@RequestBody com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto callback) {
        try {
            collection.handleCallback(callback);
        } catch (RuntimeException e) {
            // Safaricom does not retry usefully; the status check picks the payment up
            org.slf4j.LoggerFactory.getLogger(PlatformFeeController.class)
                    .error("PLATFORM_FEE_CALLBACK failed; the status check will settle it: {}", e.getMessage(), e);
        }
        return ResponseEntity.ok("OK");
    }

    @PostMapping("/reminders/run")
    @io.swagger.v3.oas.annotations.Operation(summary = "Send today's system fee reminders now",
            description = "The same run as each morning's. A reminder already queued for a charge, stage and "
                    + "phone is not queued again, so running it twice sends nothing twice.")
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite(PLATFORM_BOOK)
    public ResponseEntity<ApiResponse<PlatformFeeReminderService.RunResult>> runReminders() {
        return ResponseFactory.success("Reminders queued",
                reminders.run(java.time.LocalDate.now(java.time.ZoneId.of("Africa/Nairobi"))));
    }

    /** Terms of one company; they apply to agreements made after the change. */
    @PutMapping("/terms/{companyCode}")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.EDIT)
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite("Fee terms are set by the platform for a company; the company does not set its own.")
    public ResponseEntity<ApiResponse<Terms>> updateTerms(@PathVariable String companyCode, @RequestBody Terms terms) {
        UUID tenant = tenantRegistry.getId(companyCode);
        if (tenant == null) {
            throw new ApiException("Unknown company: " + companyCode, HttpStatus.NOT_FOUND);
        }
        return ResponseFactory.success("Fee terms updated",
                companyWork.callUnder(tenant, "platform-fee:terms", () -> fees.updateTerms(tenant, terms)));
    }

    /** Works the standing out again now, instead of waiting for the nightly run. */
    @PostMapping("/company-agreements/ensure")
    @io.swagger.v3.oas.annotations.Operation(summary = "Give every company that has none its own standing agreement",
            description = "The company's own agreement charges the system fee on whatever no investor agreement "
                    + "holds. Runs by itself every night and before each month-end run; this is for doing it now.")
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite(PLATFORM_BOOK)
    public ResponseEntity<ApiResponse<Map<String, Integer>>> ensureCompanyAgreements() {
        return ResponseFactory.success("Standing agreements checked", Map.of("created", companyAgreements.ensureAll()));
    }

    @PostMapping("/ledger/sync")
    @io.swagger.v3.oas.annotations.Operation(summary = "Post every system-fee register entry that is not in the ledgers yet",
            description = "Brings earlier charges and payments into the platform's own books, and clears what a "
                    + "paying company owed in its books. Safe to run at any time; entries already posted are left alone.")
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite(PLATFORM_BOOK)
    public ResponseEntity<ApiResponse<Map<String, Integer>>> syncLedger() {
        return ResponseFactory.success("Ledgers brought up to date", Map.of("registerEntriesPosted", platformLedger.sync()));
    }

    @PostMapping("/refresh")
    @RequiresPermission(menu = "nav-finance_investors", action = Action.EDIT)
    @PreAuthorize("hasRole('SYSADMIN')")
    @PlatformWrite(PLATFORM_BOOK)
    public ResponseEntity<ApiResponse<Map<String, Integer>>> refresh() {
        return ResponseFactory.success("Standing refreshed", Map.of("agreements", fees.refreshAll()));
    }

    /** A company admin's own company, the company a SYSADMIN selected, or null (SYSADMIN, all companies). */
    private UUID visibleTenantOrNull() {
        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null) {
            throw new ApiException("Not authenticated.", HttpStatus.UNAUTHORIZED);
        }
        if (SecurityUtils.isPlatformAdmin(caller)) {
            String selected = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
            return selected == null || selected.isBlank() ? null : tenantRegistry.getId(selected);
        }
        return tenantRegistry.getId(companyAssignment.resolveForNewRecord(null));
    }

    private UUID requireInvestorScope() {
        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null || caller.getInvestorScope() == null) {
            throw new ApiException("This account is not linked to an investor.", HttpStatus.FORBIDDEN);
        }
        return caller.getInvestorScope();
    }

    /** An agreement outside the caller's company (or investor) is "not found". */
    private void requireVisible(UUID agreementId, UUID tenant, UUID investor) {
        boolean visible = fees.balances(tenant, investor).stream().anyMatch(b -> b.agreementId().equals(agreementId));
        if (!visible) {
            throw new ApiException("Agreement not found", HttpStatus.NOT_FOUND);
        }
    }
}
