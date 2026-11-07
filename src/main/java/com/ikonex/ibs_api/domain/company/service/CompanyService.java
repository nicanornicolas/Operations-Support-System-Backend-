package com.ikonex.ibs_api.domain.company.service;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.dto.CompanyRequest;
import com.ikonex.ibs_api.domain.company.dto.CompanyResponse;
import com.ikonex.ibs_api.domain.company.dto.CompanyPaymentAccountView;
import com.ikonex.ibs_api.domain.company.dto.UpdateCompanyBrandingRequest;
import com.ikonex.ibs_api.domain.company.dto.MpesaProbeResponse;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountRequest;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountUpdateRequest;
import com.ikonex.ibs_api.domain.company.dto.PaymentReadinessResponse;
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
import java.util.UUID;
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
    private final com.ikonex.ibs_api.paymentintegration.service.PaymentAccountReadinessService paymentAccountReadinessService;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;
    private final PaymentShortCodeDirectory shortCodes;

    @org.springframework.beans.factory.annotation.Value("${mpesa.verify-credentials-on-save:true}")
    private boolean verifyCredentialsOnSave = true;

    /** "New company" alert to the platform admins; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.notification.staffalerts.StaffAlertService staffAlerts;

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
        if (!code.matches("^CMP-([A-Z]{3}-[0-9]{3}|[0-9]{4,})$")) {
            throw new ApiException("Company code must look like CMP-ABC-001 or CMP-1001 (got: " + code + ")",
                    HttpStatus.BAD_REQUEST);
        }
        if (companyRepository.existsByCode(code)) {
            throw new ApiException("Company code already exists: " + code, HttpStatus.CONFLICT);
        }
        Company company = Company.builder()
                .code(code)
                .name(request.getName().trim())
                .alias(request.getAlias().trim())
                .isActive(true)
                .build();
        company = companyRepository.saveAndFlush(company);
        eventPublisher.publishEvent(new com.ikonex.ibs_api.platform.tenancy.TenantProvisionedEvent(company.getId(), company.getCode()));

        auditLogService.log(
                SecurityUtils.getCurrentUsername(),
                AuditModules.SYSTEM_SETUP,
                "Company",
                AuditModules.Action.POST,
                "Company created: " + company.getCode(),
                "/api/v1/companies",
                true
        );
        if (staffAlerts != null) {
            String by = SecurityUtils.getCurrentUsername();
            staffAlerts.raise(new com.ikonex.ibs_api.notification.staffalerts.StaffAlert(
                    com.ikonex.ibs_api.notification.staffalerts.StaffAlertType.COMPANY_ONBOARDED, null,
                    "company-onboarded:" + company.getId(),
                    "New company: " + company.getName() + " (" + company.getCode() + ")",
                    "A company was added to the platform.\n\n"
                            + "Name: " + company.getName() + "\nCode: " + company.getCode()
                            + "\nAdded by: " + (by == null ? "unknown" : by) + "\n\n"
                            + "Next: its admin account, payment account (paybill/till), stations and routers.",
                    "/system/companies", null,
                    com.ikonex.ibs_api.notification.staffalerts.StaffAlert.Audience.platform()));
        }
        return toResponse(company);
    }

    /** Providers with a working integration. A new provider is added here together with its client. */
    private static final java.util.Set<String> SUPPORTED_PROVIDERS = java.util.Set.of("MPESA");

    @Transactional
    public PaymentAccountResponse createPaymentAccount(String companyCode, PaymentAccountRequest request) {
        Company company = companyRepository.findByCode(companyCode)
                .orElseThrow(() -> new ApiException("Company not found: " + companyCode, HttpStatus.NOT_FOUND));

        String provider = request.getProvider() == null || request.getProvider().isBlank()
                ? "MPESA" : request.getProvider().trim().toUpperCase();
        if (!SUPPORTED_PROVIDERS.contains(provider)) {
            throw new ApiException("Payment provider " + provider + " is not integrated yet. Supported: "
                    + String.join(", ", SUPPORTED_PROVIDERS), HttpStatus.BAD_REQUEST);
        }

        PaymentAccountType accountType = request.getAccountType();
        String shortCode = request.getShortCode().trim();
        if (accountType == PaymentAccountType.PAYBILL
                && request.getTillNumber() != null && !request.getTillNumber().isBlank()) {
            throw new ApiException("PAYBILL accounts must not carry a till/account reference", HttpStatus.BAD_REQUEST);
        }
        if (accountType == PaymentAccountType.TILL
                && (request.getTillNumber() == null || request.getTillNumber().isBlank())) {
            throw new ApiException("tillNumber is required for TILL accounts", HttpStatus.BAD_REQUEST);
        }
        boolean shared = Boolean.TRUE.equals(request.getShared());
        List<PaymentShortCodeDirectory.Use> others = requireShortCodeFree(provider, shortCode, company, accountType, shared);
        // A shared paybill's credentials are the paybill's: left blank, they are the ones already saved for it.
        PaymentShortCodeDirectory.Use credentialSource = shared && isBlank(request.getClientKey())
                && isBlank(request.getClientSecret()) && isBlank(request.getPasskey())
                ? others.stream().filter(PaymentShortCodeDirectory.Use::credentialsComplete).findFirst().orElse(null)
                : null;
        // An account that collects by STK push is useless without all three credentials:
        // refuse it now instead of failing at the first customer payment.
        if (accountType != PaymentAccountType.BANK && credentialSource == null
                && (isBlank(request.getClientKey()) || isBlank(request.getClientSecret()) || isBlank(request.getPasskey()))) {
            throw new ApiException("clientKey, clientSecret and passkey are all required for a " + accountType
                    + " account" + (shared && !others.isEmpty()
                    ? " (or leave all three blank to use the ones already saved for this paybill)" : ""),
                    HttpStatus.BAD_REQUEST);
        }
        String nominatedNumber = nominatedNumberOrRefuse(request.getNominatedNumber());
        // the accounts already holding the short code become shared too: the database accepts
        // a second company only when every active account with the short code says so
        if (shared) {
            others.stream().filter(other -> !other.shared()).forEach(shortCodes::markShared);
        }

        // The first collection account of a company becomes its default; a later one only when asked.
        boolean hasDefault = paymentAccountRepository.findByCompany_IdAndIsActiveTrue(company.getId()).stream()
                .anyMatch(existing -> Boolean.TRUE.equals(existing.getIsDefault())
                        && existing.getAccountType() != PaymentAccountType.BANK);
        boolean makeDefault = Boolean.TRUE.equals(request.getIsDefault())
                || (!hasDefault && accountType != PaymentAccountType.BANK);
        if (makeDefault) {
            demoteCurrentDefault(company, accountType, null);
        }

        PaymentAccount account = PaymentAccount.builder()
                .company(company)
                .provider(provider)
                .accountType(accountType)
                .shortCode(shortCode)
                .accountReference(accountType == PaymentAccountType.PAYBILL ? null : request.getTillNumber())
                .encryptedConsumerKey(credentialSource != null ? credentialSource.encryptedConsumerKey()
                        : encryptOrNull(request.getClientKey()))
                .encryptedConsumerSecret(credentialSource != null ? credentialSource.encryptedConsumerSecret()
                        : encryptOrNull(request.getClientSecret()))
                .encryptedPasskey(credentialSource != null ? credentialSource.encryptedPasskey()
                        : encryptOrNull(request.getPasskey()))
                .pullNominatedNumber(nominatedNumber)
                .isDefault(makeDefault)
                .isActive(true)
                .shared(shared)
                .build();
        account = saveRefusingConflicts(account);

        auditLogService.log(
                SecurityUtils.getCurrentUsername(),
                AuditModules.PAYMENT_INTEGRATION,
                "Payment Account",
                AuditModules.Action.POST,
                "Payment account created for " + companyCode + " (" + provider + " " + accountType + " " + shortCode
                        + (makeDefault ? ", default" : "")
                        + (shared ? ", shared with " + (others.isEmpty() ? "no other company yet"
                        : String.join(", ", others.stream().map(PaymentShortCodeDirectory.Use::companyCode).toList()))
                        + (credentialSource != null ? "; credentials of " + credentialSource.companyCode() + "'s account" : "")
                        : "") + ")",
                "/api/v1/companies/" + companyCode + "/payment-accounts",
                true
        );

        if (nominatedNumber != null && accountType != PaymentAccountType.BANK) {
            registerPullAfterCommit(account);
        }

        return toAccountResponse(account, company.getCode());
    }

    /**
     * A replaced consumer key or secret is saved only when Safaricom accepts the pair it makes
     * (the new value with the stored other half). Otherwise a mistake, or a browser filling a
     * saved login password into the form, silently stops the company's payments.
     * Switched off with {@code mpesa.verify-credentials-on-save=false} (local runs without Safaricom).
     */
    private void refuseUnusableCredentials(PaymentAccount account, PaymentAccountUpdateRequest request) {
        if (!verifyCredentialsOnSave || (isBlank(request.getClientKey()) && isBlank(request.getClientSecret()))
                || account.getAccountType() == PaymentAccountType.BANK) {
            return;
        }
        String key = !isBlank(request.getClientKey()) ? request.getClientKey().trim() : decryptOrNull(account.getEncryptedConsumerKey());
        String secret = !isBlank(request.getClientSecret()) ? request.getClientSecret().trim() : decryptOrNull(account.getEncryptedConsumerSecret());
        String refusal = mpesaService.credentialsRefusal(key, secret);
        if (refusal != null) {
            throw new ApiException(refusal + " Nothing was saved. Copy the consumer key and secret again from the "
                    + "paybill's production app on the Daraja portal.", HttpStatus.UNPROCESSABLE_ENTITY);
        }
    }

    private String decryptOrNull(String encrypted) {
        try {
            return encrypted == null || encrypted.isBlank() ? null : encryptionUtil.decrypt(encrypted);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /**
     * Replaces credentials, or changes which account is the default / whether it is active.
     * Only the fields sent are changed. An active company always keeps one default
     * collection account: the last one cannot be switched off or demoted.
     */
    @Transactional
    public PaymentAccountResponse updatePaymentAccount(String companyCode, UUID accountId, PaymentAccountUpdateRequest request) {
        Company company = companyRepository.findByCode(companyCode)
                .orElseThrow(() -> new ApiException("Company not found: " + companyCode, HttpStatus.NOT_FOUND));
        PaymentAccount account = paymentAccountRepository.findByIdAndCompany_Id(accountId, company.getId())
                .orElseThrow(() -> new ApiException("Payment account not found", HttpStatus.NOT_FOUND));

        List<String> changed = new ArrayList<>();
        refuseUnusableCredentials(account, request);
        if (!isBlank(request.getClientKey())) {
            account.setEncryptedConsumerKey(encryptionUtil.encrypt(request.getClientKey().trim()));
            changed.add("consumer key");
        }
        if (!isBlank(request.getClientSecret())) {
            account.setEncryptedConsumerSecret(encryptionUtil.encrypt(request.getClientSecret().trim()));
            changed.add("consumer secret");
        }
        if (!isBlank(request.getPasskey())) {
            account.setEncryptedPasskey(encryptionUtil.encrypt(request.getPasskey().trim()));
            changed.add("passkey");
        }

        String nominatedNumber = nominatedNumberOrRefuse(request.getNominatedNumber());
        boolean registerNow = false;
        if (nominatedNumber != null && !nominatedNumber.equals(account.getPullNominatedNumber())) {
            account.setPullNominatedNumber(nominatedNumber);
            changed.add("nominated number");
            // a number is what an unregistered account was waiting for
            registerNow = account.getAccountType() != PaymentAccountType.BANK
                    && !DarajaPullRegistrationService.STATUS_REGISTERED.equals(account.getPullRegistrationStatus())
                    && !DarajaPullRegistrationService.STATUS_ALREADY_REGISTERED.equals(account.getPullRegistrationStatus());
        }

        boolean wasDefaultAndActive = Boolean.TRUE.equals(account.getIsDefault()) && Boolean.TRUE.equals(account.getIsActive());
        boolean active = request.getIsActive() != null ? request.getIsActive() : Boolean.TRUE.equals(account.getIsActive());
        boolean isDefault = request.getIsDefault() != null ? request.getIsDefault() : Boolean.TRUE.equals(account.getIsDefault());

        boolean shared = request.getShared() != null ? request.getShared() : Boolean.TRUE.equals(account.getShared());
        if (shared != Boolean.TRUE.equals(account.getShared())) {
            if (!SecurityUtils.isPlatformAdmin()) {
                throw new ApiException("Only a system administrator may share or unshare a paybill or till.",
                        HttpStatus.FORBIDDEN);
            }
            if (!shared && active) {
                List<String> stillUsing = shortCodes.activeUses(account.getProvider(), account.getShortCode()).stream()
                        .filter(use -> !use.companyId().equals(company.getId()))
                        .map(use -> use.companyName() + " (" + use.companyCode() + ")").toList();
                if (!stillUsing.isEmpty()) {
                    throw new ApiException("Short code " + account.getShortCode() + " is still used by "
                            + String.join(", ", stillUsing) + ". Switch their accounts off before unsharing it.",
                            HttpStatus.CONFLICT);
                }
            }
            changed.add(shared ? "shared" : "no longer shared");
        }
        if (active && !Boolean.TRUE.equals(account.getIsActive())) {
            requireShortCodeFree(account.getProvider(), account.getShortCode(), company, account.getAccountType(), shared);
        }
        if (wasDefaultAndActive && !(active && isDefault) && Boolean.TRUE.equals(company.getIsActive())
                && account.getAccountType() != PaymentAccountType.BANK) {
            throw new ApiException("This is the company's default payment account. Make another account the default "
                    + "first; an active company must always have one.", HttpStatus.CONFLICT);
        }
        if (isDefault && active && !wasDefaultAndActive) {
            demoteCurrentDefault(company, account.getAccountType(), account.getId());
            changed.add("default");
        }
        if (active != Boolean.TRUE.equals(account.getIsActive())) {
            changed.add(active ? "activated" : "deactivated");
        }
        account.setIsActive(active);
        account.setIsDefault(isDefault && active);
        account.setShared(shared);
        account = saveRefusingConflicts(account);

        // never the values: only which parts changed
        auditLogService.log(
                SecurityUtils.getCurrentUsername(),
                AuditModules.PAYMENT_INTEGRATION,
                "Payment Account",
                AuditModules.Action.PUT,
                "Payment account " + account.getShortCode() + " of " + companyCode + " updated: "
                        + (changed.isEmpty() ? "no change" : String.join(", ", changed)),
                "/api/v1/companies/" + companyCode + "/payment-accounts/" + accountId,
                true
        );
        if (registerNow && Boolean.TRUE.equals(account.getIsActive())) {
            registerPullAfterCommit(account);
        }
        return toAccountResponse(account, company.getCode());
    }

    /** Can each active company take payments? SYSADMIN sees all; others their own company. */
    public List<PaymentReadinessResponse> getPaymentReadiness() {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        return paymentAccountReadinessService.checkActiveCompanies().stream()
                .filter(readiness -> scope == null || scope.equalsIgnoreCase(readiness.companyCode()))
                .toList();
    }

    /**
     * A paybill or till number already active under another company is refused unless it is
     * deliberately shared (system administrators only) and is the same kind of account. Read
     * across every company: from inside one company's work row security would hide the others,
     * which is how a refusal used to surface as an internal error instead of this message.
     *
     * @return the other companies' active accounts with this short code
     */
    private List<PaymentShortCodeDirectory.Use> requireShortCodeFree(String provider, String shortCode, Company company,
                                                                    PaymentAccountType accountType, boolean shared) {
        List<PaymentShortCodeDirectory.Use> uses = shortCodes.activeUses(provider, shortCode);
        if (uses.stream().anyMatch(use -> use.companyId().equals(company.getId()))) {
            throw new ApiException("This company already has an active account with short code " + shortCode,
                    HttpStatus.CONFLICT);
        }
        if (shared && !SecurityUtils.isPlatformAdmin()) {
            throw new ApiException("Only a system administrator may share a paybill or till between companies.",
                    HttpStatus.FORBIDDEN);
        }
        if (uses.isEmpty()) {
            return uses;
        }
        if (!shared) {
            // only a system administrator is told whose it is: company staff never learn another company's name
            if (!SecurityUtils.isPlatformAdmin()) {
                throw new ApiException("Short code " + shortCode + " is already in use by another company",
                        HttpStatus.CONFLICT);
            }
            String holders = String.join(", ", uses.stream()
                    .map(use -> use.companyName() + " (" + use.companyCode() + ")").distinct().toList());
            throw new ApiException("Short code " + shortCode + " is already used by " + holders + ". If these companies "
                    + "really collect through the same " + accountType.name().toLowerCase() + ", add it as a shared account.",
                    HttpStatus.CONFLICT);
        }
        uses.stream().filter(use -> !use.accountType().equals(accountType.name())).findFirst().ifPresent(use -> {
            throw new ApiException("Short code " + shortCode + " is a " + use.accountType() + " of " + use.companyName()
                    + "; it can only be shared as a " + use.accountType() + ".", HttpStatus.CONFLICT);
        });
        return uses;
    }

    /**
     * Saves now, not at commit, so a refusal by the database (two people adding the same
     * short code at once) is answered here with a readable conflict. Left to the commit it
     * became "Transaction silently rolled back" and an internal error.
     */
    private PaymentAccount saveRefusingConflicts(PaymentAccount account) {
        try {
            return paymentAccountRepository.saveAndFlush(account);
        } catch (org.springframework.dao.DataIntegrityViolationException conflict) {
            String cause = conflict.getMostSpecificCause().getMessage();
            log.warn("Payment account {} refused by the database: {}", account.getShortCode(), cause);
            throw new ApiException(cause != null && cause.contains("Short code") && SecurityUtils.isPlatformAdmin()
                    ? cause.replaceFirst("^ERROR:\\s*", "").split("\\n")[0]
                    : "Short code " + account.getShortCode() + " clashes with an account that already exists.",
                    HttpStatus.CONFLICT);
        }
    }

    /** One default per company and account type: the previous default steps down in the same transaction. */
    private void demoteCurrentDefault(Company company, PaymentAccountType accountType, UUID exceptAccountId) {
        paymentAccountRepository
                .findByCompany_IdAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(company.getId(), accountType)
                .filter(current -> !current.getId().equals(exceptAccountId))
                .ifPresent(current -> {
                    current.setIsDefault(false);
                    paymentAccountRepository.saveAndFlush(current);
                });
    }

    private String encryptOrNull(String value) {
        return isBlank(value) ? null : encryptionUtil.encrypt(value.trim());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String nominatedNumberOrRefuse(String raw) {
        try {
            return DarajaPullRegistrationService.normalizeNominatedNumber(raw);
        } catch (IllegalArgumentException invalid) {
            throw new ApiException(invalid.getMessage(), HttpStatus.BAD_REQUEST);
        }
    }

    /**
     * Registers the shortcode for Daraja Transaction Pull once the account is committed.
     * The registration runs in its own transaction, which cannot see a row this transaction
     * has not committed yet, so it is hooked to the commit. It never propagates a failure:
     * adding a payment account must not depend on Safaricom being reachable. The outcome is
     * recorded on the account and shown with it; it can be repeated from
     * POST /api/v1/payments/mpesa/pull/register/{paymentAccountId}.
     */
    private void registerPullAfterCommit(PaymentAccount account) {
        UUID accountId = account.getId();
        String shortCode = account.getShortCode();
        String actor = SecurityUtils.getCurrentUsername();
        Runnable register = () -> {
            try {
                darajaPullRegistrationService.register(accountId, actor);
            } catch (Exception ex) {
                log.warn("[Daraja-Pull] Could not register shortcode {}: {}", shortCode, ex.getMessage());
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            register.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                register.run();
            }
        });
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
                            toResponse(company),
                            account.getId(),
                            paymentAccountReadinessService.credentialsComplete(account),
                            account.getPullRegistrationStatus(),
                            account.getPullRegisteredAt(),
                            account.getPullRegistrationError(),
                            account.getPullNominatedNumber(),
                            account.getShared(),
                            // the other companies' names are for system administrators only
                            Boolean.TRUE.equals(account.getShared()) && Boolean.TRUE.equals(account.getIsActive())
                                    && SecurityUtils.isPlatformAdmin()
                                    ? shortCodes.activeUses(account.getProvider(), account.getShortCode()).stream()
                                    .filter(use -> !use.companyId().equals(company.getId()))
                                    .map(PaymentShortCodeDirectory.Use::companyName).distinct().toList()
                                    : List.of()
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
                .provider(account.getProvider())
                .credentialsComplete(paymentAccountReadinessService.credentialsComplete(account))
                .shared(account.getShared())
                .build();
    }
}
