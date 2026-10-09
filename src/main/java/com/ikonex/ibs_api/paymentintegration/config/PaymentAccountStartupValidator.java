package com.ikonex.ibs_api.paymentintegration.config;

import com.ikonex.ibs_api.domain.company.dto.PaymentReadinessResponse;
import com.ikonex.ibs_api.paymentintegration.service.PaymentAccountReadinessService;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.paymentintegration.service.DarajaPullRegistrationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/** Reports at startup which active companies can take payments, and retries Daraja Pull registration. */
@Slf4j
@Component
@Order(2)
@RequiredArgsConstructor
public class PaymentAccountStartupValidator implements ApplicationRunner {

    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;
    private final DarajaPullRegistrationService darajaPullRegistrationService;
    private final PaymentAccountReadinessService readinessService;
    private final com.ikonex.ibs_api.platform.tenancy.TenantRunner tenantRunner;

    @Value("${spring.flyway.enabled:true}")
    private boolean flywayEnabled;

    /**
     * false (default): a company without a usable account is reported and cannot take
     * payments, but one company's missing account never stops the platform for the others.
     * true: refuse to start, as before, for single-company installations that prefer it.
     */
    @Value("${payments.startup.fail-on-unready-company:false}")
    private boolean failOnUnreadyCompany;

    /**
     * Start-up work belongs to no company. Under row security such work sees no payment
     * account at all, so the check reads in platform scope (every company, read-only).
     */
    @Override
    public void run(ApplicationArguments args) {
        tenantRunner.callAsPlatform("startup:payment-accounts", () -> {
            check();
            return null;
        });
    }

    private void check() {
        List<Company> activeCompanies;
        try {
            activeCompanies = companyRepository.findByIsActiveTrue();
        } catch (InvalidDataAccessResourceUsageException e) {
            if (!flywayEnabled) {
                log.info("Payment-account startup validation skipped because company tables are unavailable while Flyway is disabled.");
                return;
            }
            throw e;
        }
        // Every active company in the database is checked: none is named in code, so a
        // newly onboarded company is covered from its first restart.
        int notReady = 0;
        for (Company company : activeCompanies) {
            PaymentReadinessResponse readiness = readinessService.check(company);
            if (readiness.ready()) {
                log.info("Payment-account startup validation: {} ready ({} {} {}).", company.getCode(),
                        readiness.provider(), readiness.accountType(), readiness.shortCode());
                continue;
            }
            notReady++;
            // Payments for this company fail closed (MpesaService never falls back to another
            // company's account), so the other companies keep working.
            log.error("PAYMENT_ACCOUNT_NOT_READY company={} problem=\"{}\" — this company cannot take payments "
                    + "until it is fixed (POST/PUT /api/v1/companies/{}/payment-accounts).",
                    company.getCode(), readiness.problem(), company.getCode());
        }
        if (notReady > 0 && failOnUnreadyCompany) {
            throw new IllegalStateException(notReady + " active company(ies) cannot take payments "
                    + "(payments.startup.fail-on-unready-company=true). Refusing to start.");
        }
        log.info("Payment-account startup validation finished: {} of {} active companies ready.",
                activeCompanies.size() - notReady, activeCompanies.size());

        validatePullRegistration();
    }

    /**
     * Retries Pull registration for accounts that have never registered or whose last
     * attempt failed, and WARNS about whatever is still not registered.
     *
     * Deliberately never throws. A shortcode that is not registered for Transaction
     * Pull degrades reconciliation — the sweep returns nothing and the reconciliation
     * endpoint reports NOT_RUN — but the tenant can still take payments, provision
     * subscribers and serve traffic. Refusing to boot over it would convert a degraded
     * audit trail into a payment outage. The missing-account check above is the one that
     * legitimately justifies failing startup; this is not.
     */
    private void validatePullRegistration() {
        int attempted;
        try {
            attempted = darajaPullRegistrationService.registerUnregisteredIfEnabled("SYSTEM");
        } catch (Exception e) {
            log.warn("Daraja Pull registration could not be attempted at startup: {}. "
                    + "Reconciliation will report NOT_RUN until it succeeds; retry with "
                    + "POST /api/v1/payments/mpesa/pull/register/{paymentAccountId}.", e.getMessage());
            return;
        }
        if (attempted > 0) {
            log.info("Daraja Pull registration attempted for {} payment account(s) at startup.", attempted);
        }

        List<PaymentAccount> unregistered =
                paymentAccountRepository.findByIsActiveTrueAndPullRegistrationStatusNotRegistered();
        if (unregistered.isEmpty()) {
            log.info("Daraja Pull startup validation passed: every active payment account is registered.");
            return;
        }
        log.warn("{} active payment account(s) are not registered for Daraja Transaction Pull "
                        + "(shortcode {}). M-Pesa collection is unaffected, but the Pull reconciliation sweep "
                        + "returns nothing for them and the reconciliation endpoint will report NOT_RUN instead of "
                        + "CONFIRMED. Retry with POST /api/v1/payments/mpesa/pull/register/{{paymentAccountId}}.",
                unregistered.size(),
                unregistered.stream().map(PaymentAccount::getShortCode).toList());
    }
}
