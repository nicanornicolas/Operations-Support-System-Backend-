package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.dto.CompanyRequest;
import com.ikonex.ibs_api.domain.company.dto.CompanyResponse;
import com.ikonex.ibs_api.domain.company.dto.CompanyPaymentAccountView;
import com.ikonex.ibs_api.domain.company.dto.UpdateCompanyBrandingRequest;
import com.ikonex.ibs_api.domain.company.dto.MpesaProbeResponse;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountRequest;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountResponse;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.paymentintegration.service.DarajaPullRegistrationService;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class CompanyService {

    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;
    private final EncryptionUtil encryptionUtil;
    private final AuditLogService auditLogService;
    private final ScopedQueryService scopedQueryService;
    private final MpesaService mpesaService;
    private final DarajaPullRegistrationService darajaPullRegistrationService;

    private static final Pattern HEX_COLOR_PATTERN = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^[0-9+\\-]+$");
    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9\\-]*[a-z0-9]$|^[a-z0-9]$");

    public List<CompanyResponse> listCompanies() {
        String effectiveScope = scopedQueryService.resolveEffectiveCompanyScope(null);
        if (effectiveScope == null) {
            return companyRepository.findByIsActiveTrue().stream()
                    .map(this::toResponse)
                    .toList();
        }
        Company company = companyRepository.findByCode(effectiveScope)
                .filter(Company::getIsActive)
                .orElse(null);
        if (company == null) {
            return new ArrayList<>();
        }
        return List.of(toResponse(company));
    }

    public CompanyResponse getCompany(String code) {
        String effectiveScope = scopedQueryService.resolveEffectiveCompanyScope(code);
        if (effectiveScope != null && !effectiveScope.equals(code)) {
            throw new AccessDeniedException("Unauthorized company scope requested.");
        }
        Company company = companyRepository.findByCode(code)
                .orElseThrow(() -> new ApiException("Company not found: " + code, HttpStatus.NOT_FOUND));
        return toResponse(company);
    }

    @Transactional
    public CompanyResponse createCompany(CompanyRequest request) {
        String code = request.getCode().trim().toUpperCase();
        if (companyRepository.existsByCode(code)) {
            throw new ApiException("Company code already exists: " + code, HttpStatus.CONFLICT);
        }
        Company company = Company.builder()
                .code(code)
                .name(request.getName().trim())
                .alias(request.getAlias().trim())
                .isActive(true)
                .build();
        company = companyRepository.save(company);
        auditLogService.log(
                SecurityUtils.getCurrentUsername(),
                AuditModules.SYSTEM_SETUP,
                "Company",
                AuditModules.Action.POST,
                "Company created: " + company.getCode(),
                "/api/v1/companies",
                true
        );
        return toResponse(company);
    }

    @Transactional
    public PaymentAccountResponse createPaymentAccount(String companyCode, PaymentAccountRequest request) {
        Company company = companyRepository.findByCode(companyCode)
                .orElseThrow(() -> new ApiException("Company not found: " + companyCode, HttpStatus.NOT_FOUND));

        PaymentAccountType accountType = request.getAccountType();
        if (accountType == PaymentAccountType.PAYBILL
                && request.getTillNumber() != null && !request.getTillNumber().isBlank()) {
            throw new ApiException("PAYBILL accounts must not carry a till/account reference", HttpStatus.BAD_REQUEST);
        }
        if (accountType == PaymentAccountType.TILL
                && (request.getTillNumber() == null || request.getTillNumber().isBlank())) {
            throw new ApiException("tillNumber is required for TILL accounts", HttpStatus.BAD_REQUEST);
        }

        PaymentAccount account = PaymentAccount.builder()
                .company(company)
                .provider("MPESA")
                .accountType(accountType)
                .shortCode(request.getShortCode())
                .accountReference(accountType == PaymentAccountType.PAYBILL ? null : request.getTillNumber())
                .encryptedConsumerKey(request.getClientKey() != null ? encryptionUtil.encrypt(request.getClientKey()) : null)
                .encryptedConsumerSecret(request.getClientSecret() != null ? encryptionUtil.encrypt(request.getClientSecret()) : null)
                .isDefault(Boolean.TRUE.equals(request.getIsDefault()))
                .isActive(true)
                .build();
        account = paymentAccountRepository.save(account);

        auditLogService.log(
                SecurityUtils.getCurrentUsername(),
                AuditModules.PAYMENT_INTEGRATION,
                "Payment Account",
                AuditModules.Action.POST,
                "Payment account created for " + companyCode + " (" + accountType + " " + request.getShortCode() + ")",
                "/api/v1/companies/" + companyCode + "/payment-accounts",
                true
        );
        registerPullBestEffort(account);
        return toAccountResponse(account, company.getCode());
    }

    /**
     * Registers the new shortcode for Daraja Transaction Pull. Runs AFTER the account is
     * committed and never propagates a failure: onboarding a tenant must not depend on
     * Safaricom being reachable, and an unregistered shortcode only degrades
     * reconciliation. The outcome is recorded on the account row and can be retried from
     * POST /api/v1/payments/mpesa/pull/register/{paymentAccountId}.
     */
    private void registerPullBestEffort(PaymentAccount account) {
        try {
            darajaPullRegistrationService.register(account.getId(), "SYSTEM");
        } catch (Exception ex) {
            log.warn("[Daraja-Pull] Could not register shortcode {} during onboarding: {}",
                    account.getShortCode(), ex.getMessage());
        }
    }

    public List<CompanyPaymentAccountView> getCompanyPaymentAccounts(String code) {
        scopedQueryService.resolveEffectiveCompanyScope(code);
        Company company = companyRepository.findByCode(code)
                .orElseThrow(() -> new ApiException("Company not found: " + code, HttpStatus.NOT_FOUND));
        List<PaymentAccount> accounts = paymentAccountRepository.findByCompany_IdOrderByAccountType(company.getId());
        return accounts.stream()
                .map(account -> {
                    String maskedKey = null;
                    if (account.getEncryptedConsumerKey() != null) {
                        try {
                            String rawKey = encryptionUtil.decrypt(account.getEncryptedConsumerKey());
                            if (rawKey != null && rawKey.length() > 4) {
                                maskedKey = "****" + rawKey.substring(rawKey.length() - 4);
                            }
                        } catch (Exception e) {
                            maskedKey = "****";
                        }
                    }
                    return new CompanyPaymentAccountView(
                            account.getAccountType(),
                            account.getShortCode(),
                            account.getAccountReference(),
                            account.getIsDefault(),
                            account.getIsActive(),
                            account.getProvider(),
                            maskedKey,
                            toResponse(company)
                    );
                })
                .toList();
    }

    @Transactional
    public CompanyResponse updateCompanyBranding(String code, UpdateCompanyBrandingRequest request) {
        String effectiveScope = scopedQueryService.resolveEffectiveCompanyScope(code);
        if (effectiveScope != null && !effectiveScope.equals(code)) {
            throw new AccessDeniedException("Unauthorized company scope requested.");
        }
        Company company = companyRepository.findByCode(code)
                .orElseThrow(() -> new ApiException("Company not found: " + code, HttpStatus.NOT_FOUND));

        if (request.getPrimaryColor() != null && !HEX_COLOR_PATTERN.matcher(request.getPrimaryColor()).matches()) {
            throw new ApiException("primaryColor must be a valid hex color (#RRGGBB)", HttpStatus.BAD_REQUEST);
        }
        if (request.getSecondaryColor() != null && !HEX_COLOR_PATTERN.matcher(request.getSecondaryColor()).matches()) {
            throw new ApiException("secondaryColor must be a valid hex color (#RRGGBB)", HttpStatus.BAD_REQUEST);
        }
        if (request.getSupportPhone() != null && !request.getSupportPhone().isBlank() && !PHONE_PATTERN.matcher(request.getSupportPhone()).matches()) {
            throw new ApiException("supportPhone must contain only digits, +, or dashes", HttpStatus.BAD_REQUEST);
        }
        if (request.getSubdomain() != null && !request.getSubdomain().isBlank() && !SLUG_PATTERN.matcher(request.getSubdomain().toLowerCase()).matches()) {
            throw new ApiException("subdomain must be DNS-safe (lowercase letters, digits, hyphens)", HttpStatus.BAD_REQUEST);
        }
        if (request.getCustomDomain() != null && !request.getCustomDomain().isBlank() && !SLUG_PATTERN.matcher(request.getCustomDomain().toLowerCase().replaceAll("\\.", "-")).matches()) {
            throw new ApiException("customDomain must be DNS-safe", HttpStatus.BAD_REQUEST);
        }

        if (request.getPrimaryColor() != null) company.setPrimaryColor(request.getPrimaryColor());
        if (request.getSecondaryColor() != null) company.setSecondaryColor(request.getSecondaryColor());
        if (request.getLogoUrl() != null) company.setLogoUrl(request.getLogoUrl());
        if (request.getSupportPhone() != null) company.setSupportPhone(request.getSupportPhone());
        if (request.getSupportEmail() != null) company.setSupportEmail(request.getSupportEmail());
        if (request.getSubdomain() != null) company.setSubdomain(request.getSubdomain());
        if (request.getCustomDomain() != null) company.setCustomDomain(request.getCustomDomain());

        company = companyRepository.save(company);

        auditLogService.log(
                SecurityUtils.getCurrentUsername(),
                AuditModules.SYSTEM_SETUP,
                "Company",
                AuditModules.Action.PUT,
                "Branding updated for company: " + code,
                "/api/v1/companies/" + code + "/branding",
                true
        );

        return toResponse(company);
    }

    public MpesaProbeResponse testCompanyPaymentAccount(String code) {
        scopedQueryService.resolveEffectiveCompanyScope(code);
        MpesaService.AccessTokenProbe probe = mpesaService.probeAccessToken(code);
        return new MpesaProbeResponse(probe.ok(), probe.message(), probe.latencyMs());
    }

    private CompanyResponse toResponse(Company company) {
        return CompanyResponse.builder()
                .id(company.getId())
                .code(company.getCode())
                .name(company.getName())
                .alias(company.getAlias())
                .isActive(company.getIsActive())
                .subdomain(company.getSubdomain())
                .customDomain(company.getCustomDomain())
                .customDomainVerified(company.getCustomDomainVerified())
                .primaryColor(company.getPrimaryColor())
                .secondaryColor(company.getSecondaryColor())
                .logoUrl(company.getLogoUrl())
                .supportPhone(company.getSupportPhone())
                .supportEmail(company.getSupportEmail())
                .build();
    }

    private PaymentAccountResponse toAccountResponse(PaymentAccount account, String companyCode) {
        return PaymentAccountResponse.builder()
                .id(account.getId())
                .companyCode(companyCode)
                .accountType(account.getAccountType())
                .shortCode(account.getShortCode())
                .accountReference(account.getAccountReference())
                .isDefault(account.getIsDefault())
                .isActive(account.getIsActive())
                .build();
    }
}
