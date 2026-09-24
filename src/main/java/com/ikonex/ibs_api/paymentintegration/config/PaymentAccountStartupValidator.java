package com.ikonex.ibs_api.paymentintegration.config;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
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

    private static final Set<String> MANAGED_COMPANY_CODES = Set.of(
            "CMP-BSM-001",
            "CMP-BDK-001",
            "CMP-ADR-001"
    );

    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;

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
    }
}
