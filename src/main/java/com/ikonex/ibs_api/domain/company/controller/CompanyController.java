package com.ikonex.ibs_api.domain.company.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.domain.company.dto.CompanyRequest;
import com.ikonex.ibs_api.domain.company.dto.CompanyResponse;
import com.ikonex.ibs_api.domain.company.dto.CompanyPaymentAccountView;
import com.ikonex.ibs_api.domain.company.dto.UpdateCompanyBrandingRequest;
import com.ikonex.ibs_api.domain.company.dto.MpesaProbeResponse;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountRequest;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountResponse;
import com.ikonex.ibs_api.domain.company.service.CompanyService;
import com.ikonex.ibs_api.security.stepup.RequireStepUp;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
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

@com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Companies and their payment accounts are administered by the platform; the company is named in the path")
@RequiresPermission(menu = "nav-system_companies")
@RestController
@RequestMapping("/api/v1/companies")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
@Tag(name = "Companies", description = "Multi-tenant company + payment-account management")
public class CompanyController {

    private final CompanyService companyService;
    private final com.ikonex.ibs_api.domain.company.service.CompanyRemovalService companyRemovalService;
    private final com.ikonex.ibs_api.systemsetup.service.AuditLogService auditLogService;

    @Operation(summary = "List active companies (feeds the tenant-context switcher)",
               security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping
    public ResponseEntity<ApiResponse<List<CompanyResponse>>> list() {
        return ResponseFactory.success("Companies loaded successfully", companyService.listCompanies());
    }

    @Operation(summary = "Get a company by code", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/{code}")
    public ResponseEntity<ApiResponse<CompanyResponse>> getByCode(@PathVariable String code) {
        return ResponseFactory.success("Company loaded successfully", companyService.getCompany(code));
    }

    @Operation(summary = "Create a company", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<CompanyResponse>> create(@Valid @RequestBody CompanyRequest request) {
        return ResponseFactory.created("Company created successfully", companyService.createCompany(request));
    }

    @Operation(summary = "Remove a company: deleted when nothing refers to it, retired otherwise (system administrators)",
               description = "Owner, 2026-11-11. Retired: switched off and left out of company lists, its accounts no longer "
                       + "sign in, its routers retired (history) or deleted (none); every record is kept. The request must "
                       + "repeat the company code as `confirm`.",
               security = @SecurityRequirement(name = "bearerAuth"))
    @org.springframework.web.bind.annotation.DeleteMapping("/{code}")
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<com.ikonex.ibs_api.domain.company.service.CompanyRemovalService.Outcome>> remove(
            @PathVariable String code, @org.springframework.web.bind.annotation.RequestParam String confirm) {
        if (confirm == null || !confirm.trim().equalsIgnoreCase(code)) {
            throw new com.ikonex.ibs_api.common.exception.ApiException(
                    "Type the company code to confirm.", org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        var outcome = companyRemovalService.remove(code);
        auditLogService.log(com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername(),
                com.ikonex.ibs_api.common.audit.AuditModules.SYSTEM_SETUP,
                outcome.deleted() ? "Delete Company" : "Retire Company",
                com.ikonex.ibs_api.common.audit.AuditModules.Action.DELETE,
                (outcome.deleted() ? "Deleted company " : "Retired company ") + outcome.code() + " (" + outcome.name() + ")"
                        + (outcome.deleted() ? "" : "; routers retired or deleted: " + outcome.routersRetired()
                        + (outcome.routersKept().isEmpty() ? "" : "; kept: " + String.join(" | ", outcome.routersKept()))),
                "/api/v1/companies/" + code, true);
        String message = outcome.deleted()
                ? "Company deleted"
                : "Company retired: it has records, so they are kept and the company is hidden. Its accounts no longer sign in."
                + (outcome.routersKept().isEmpty() ? "" : " Some routers were kept: " + String.join("; ", outcome.routersKept()));
        return ResponseFactory.success(message, outcome);
    }

    @Operation(summary = "Add a payment account to a company",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/{code}/payment-accounts")
    @PreAuthorize("hasRole('SYSADMIN')")
    @RequireStepUp
    public ResponseEntity<ApiResponse<PaymentAccountResponse>> createPaymentAccount(
            @PathVariable String code,
            @Valid @RequestBody PaymentAccountRequest request) {
        return ResponseFactory.created("Payment account created successfully",
                companyService.createPaymentAccount(code, request));
    }

    @Operation(summary = "Change a payment account: replace credentials, make it the default, activate or deactivate it",
               description = "Only the fields sent are changed. The short code cannot be changed: add a new account instead. "
                       + "An active company's last default account cannot be switched off or demoted.",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PutMapping("/{code}/payment-accounts/{accountId}")
    @PreAuthorize("hasRole('SYSADMIN')")
    @RequireStepUp
    public ResponseEntity<ApiResponse<PaymentAccountResponse>> updatePaymentAccount(
            @PathVariable String code,
            @PathVariable java.util.UUID accountId,
            @Valid @RequestBody com.ikonex.ibs_api.domain.company.dto.PaymentAccountUpdateRequest request) {
        return ResponseFactory.success("Payment account updated successfully",
                companyService.updatePaymentAccount(code, accountId, request));
    }

    @Operation(summary = "Can each active company take mobile-money payments?",
               description = "One line per active company: ready, or what is missing (no default account, a credential "
                       + "missing or unreadable). SYSADMIN sees every company, others their own. Reads stored data only; "
                       + "use the payment-account test to check the provider accepts the credentials.",
               security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/payment-readiness")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    public ResponseEntity<ApiResponse<List<com.ikonex.ibs_api.domain.company.dto.PaymentReadinessResponse>>> paymentReadiness() {
        return ResponseFactory.success("Payment readiness loaded successfully", companyService.getPaymentReadiness());
    }

    @Operation(summary = "Get masked payment accounts for a company",
               security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/{code}/payment-accounts")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    public ResponseEntity<ApiResponse<List<CompanyPaymentAccountView>>> getPaymentAccounts(@PathVariable String code) {
        return ResponseFactory.success("Payment accounts loaded successfully",
                companyService.getCompanyPaymentAccounts(code));
    }

    @Operation(summary = "Update company branding (colors, logo, phone, email, subdomain, customDomain)",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PutMapping("/{code}/branding")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    public ResponseEntity<ApiResponse<CompanyResponse>> updateBranding(
            @PathVariable String code,
            @Valid @RequestBody UpdateCompanyBrandingRequest request) {
        return ResponseFactory.success("Branding updated successfully",
                companyService.updateCompanyBranding(code, request));
    }

    @Operation(summary = "Test M-Pesa payment account connectivity for a company",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/{code}/payment-accounts/test")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    public ResponseEntity<ApiResponse<MpesaProbeResponse>> testPaymentAccount(@PathVariable String code) {
        return ResponseFactory.success("Payment account test completed",
                companyService.testCompanyPaymentAccount(code));
    }
}
