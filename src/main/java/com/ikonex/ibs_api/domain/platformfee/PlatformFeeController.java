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
