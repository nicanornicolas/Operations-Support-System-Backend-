package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.dto.CompanyRequest;
import com.ikonex.ibs_api.domain.company.dto.CompanyResponse;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountRequest;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountResponse;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CompanyService {

    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;
    private final EncryptionUtil encryptionUtil;
    private final AuditLogService auditLogService;

    public List<CompanyResponse> listCompanies() {
        return companyRepository.findByIsActiveTrue().stream()
                .map(this::toResponse)
                .toList();
    }

    public CompanyResponse getCompany(String code) {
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
        // V35-CHK-safe: PAYBILL rows must leave account_reference NULL.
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
        return toAccountResponse(account, company.getCode());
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