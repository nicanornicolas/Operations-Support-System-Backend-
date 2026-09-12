package com.ikonex.ibs_api.paymentintegration.config;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Bootstraps the three operating companies and their default PAYBILL accounts
 * from per-company environment credentials.
 *
 * Runs BEFORE {@link PaymentAccountStartupValidator} (@Order(2)) so active
 * companies always have a valid, encrypted payment account in the database.
 *
 * Companies whose env credentials are placeholders/missing are upserted as
 * INACTIVE with no payment account, keeping the startup validator green.
 */
@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class CompanyPaymentAccountSeeder implements ApplicationRunner {

    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;
    private final EncryptionUtil encryptionUtil;
    private final CompanyMpesaCredentialsResolver credentialsResolver;

    private record CompanySeed(String code, String name, String alias) {}

    private static final List<CompanySeed> SEEDS = List.of(
            new CompanySeed("CMP-BSM-001", "Beesmart", "BSM"),
            new CompanySeed("CMP-BDK-001", "Bedak", "BDK"),
            new CompanySeed("CMP-ADR-001", "Adrinold", "ADR")
    );

    @Value("${mpesa.seed-companies-on-startup:true}")
    private boolean seedEnabled;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!seedEnabled) {
            log.info("Seeder: company/payment-account seeding disabled via mpesa.seed-companies-on-startup=false.");
            return;
        }
        for (CompanySeed seed : SEEDS) {
            Optional<CompanyMpesaCredentialsResolver.EnvMpesaCredentials> creds =
                    credentialsResolver.forCompany(seed.code());
            if (creds.isEmpty()) {
                upsertCompany(seed, false);
                log.info("Seeder: company {} ({}) left inactive — no configured M-Pesa env credentials.",
                        seed.code(), seed.name());
                continue;
            }

            Company company = upsertCompany(seed, true);
            CompanyMpesaCredentialsResolver.EnvMpesaCredentials c = creds.get();
            upsertPaybillAccount(company, c);
            log.info("Seeder: company {} ({}) active with default PAYBILL {}.",
                    seed.code(), seed.name(), c.shortCode());
        }
    }

    private Company upsertCompany(CompanySeed seed, boolean active) {
        Company company = companyRepository.findByCode(seed.code()).orElseGet(() -> {
            Company created = new Company();
            created.setCode(seed.code());
            return created;
        });
        company.setName(seed.name());
        company.setAlias(seed.alias());
        company.setIsActive(active);
        return companyRepository.save(company);
    }

    private void upsertPaybillAccount(Company company, CompanyMpesaCredentialsResolver.EnvMpesaCredentials c) {
        PaymentAccount account = paymentAccountRepository
                .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                        company.getCode(), PaymentAccountType.PAYBILL)
                .orElseGet(PaymentAccount::new);

        account.setCompany(company);
        account.setProvider("MPESA");
        account.setAccountType(PaymentAccountType.PAYBILL);
        account.setShortCode(c.shortCode());
        account.setAccountReference(c.shortCode());
        account.setEncryptedConsumerKey(encryptionUtil.encrypt(c.consumerKey()));
        account.setEncryptedConsumerSecret(encryptionUtil.encrypt(c.consumerSecret()));
        account.setEncryptedPasskey(encryptionUtil.encrypt(c.passkey()));
        account.setIsDefault(true);
        account.setIsActive(true);
        paymentAccountRepository.save(account);
    }
}