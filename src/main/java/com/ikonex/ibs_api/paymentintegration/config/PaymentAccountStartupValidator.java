package com.ikonex.ibs_api.paymentintegration.config;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/** Fails startup before a company-scoped STK request can use the wrong account. */
@Slf4j
@Component
@Order(2)
@RequiredArgsConstructor
public class PaymentAccountStartupValidator implements ApplicationRunner {

    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;

    @Override
    public void run(ApplicationArguments args) {
        List<Company> activeCompanies = companyRepository.findByIsActiveTrue();
        for (Company company : activeCompanies) {
            boolean paybill = paymentAccountRepository
                    .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                            company.getCode(), PaymentAccountType.PAYBILL)
                    .isPresent();
            boolean till = !paybill && paymentAccountRepository
                    .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                            company.getCode(), PaymentAccountType.TILL)
                    .isPresent();
            if (!paybill && !till) {
                throw new IllegalStateException("Active company " + company.getCode()
                        + " has no default active PAYBILL or TILL payment account. Refusing to start.");
            }
            log.info("Payment-account startup validation selected {} for company {}.",
                    paybill ? PaymentAccountType.PAYBILL : PaymentAccountType.TILL, company.getCode());
        }
        log.info("Payment-account startup validation passed for {} active companies.", activeCompanies.size());
    }
}
