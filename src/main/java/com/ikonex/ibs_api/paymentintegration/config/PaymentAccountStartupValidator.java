package com.ikonex.ibs_api.paymentintegration.config;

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

/** Fails startup before a company-scoped STK request can use the wrong account. */
@Slf4j
@Component
@Order(2)
@RequiredArgsConstructor
public class PaymentAccountStartupValidator implements ApplicationRunner {

    // CMP-BSM-001 was retired (V2026100402). CMP-BST-001 joins this list only once it has an
    // active default payment account: listing it earlier would fail startup.
    private static final Set<String> MANAGED_COMPANY_CODES = Set.of(
            "CMP-BDK-001",
            "CMP-ADR-001"
    );

    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;
    private final DarajaPullRegistrationService darajaPullRegistrationService;

    @Value("${spring.flyway.enabled:true}")
    private boolean flywayEnabled;

    @Override
    public void run(ApplicationArguments args) {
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
        for (Company company : activeCompanies) {
            String companyCode = company.getCode();
            if (!MANAGED_COMPANY_CODES.contains(companyCode)) {
                log.warn("Skipping payment-account startup validation for unmanaged active company {}. " +
                                "This legacy or stale tenant must be reconciled separately.", companyCode);
                continue;
            }

            boolean paybill = paymentAccountRepository
                    .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                            companyCode, PaymentAccountType.PAYBILL)
                    .isPresent();
            boolean till = !paybill && paymentAccountRepository
                    .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                            companyCode, PaymentAccountType.TILL)
                    .isPresent();
            if (!paybill && !till) {
                throw new IllegalStateException("Active company " + companyCode
                        + " has no default active PAYBILL or TILL payment account. Refusing to start.");
            }
            log.info("Payment-account startup validation selected {} for company {}.",
                    paybill ? PaymentAccountType.PAYBILL : PaymentAccountType.TILL, companyCode);
        }
        log.info("Payment-account startup validation passed for {} active managed companies.",
                activeCompanies.stream().filter(company -> MANAGED_COMPANY_CODES.contains(company.getCode())).count());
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
