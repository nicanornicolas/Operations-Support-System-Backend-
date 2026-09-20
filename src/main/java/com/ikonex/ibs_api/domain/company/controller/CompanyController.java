package com.ikonex.ibs_api.domain.company.controller;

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

@RestController
@RequestMapping("/api/v1/companies")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
@Tag(name = "Companies", description = "Multi-tenant company + payment-account management")
public class CompanyController {

    private final CompanyService companyService;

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
