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
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.stereotype.Component;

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
    private final com.ikonex.ibs_api.platform.tenancy.TenantRunner tenantRunner;

    private record CompanySeed(String code, String name, String alias) {}

    private static final List<CompanySeed> SEEDS = List.of(
            // CMP-BSM-001 was merged into CMP-BST-001 and retired (V2026100402); never re-seed it.
            new CompanySeed("CMP-BST-001", "BEESMART", "BST"),
            new CompanySeed("CMP-BDK-001", "Bedak", "BDK"),
            new CompanySeed("CMP-ADR-001", "Adrinold", "ADR")
    );

    @Value("${mpesa.seed-companies-on-startup:true}")
    private boolean seedEnabled;

    @Value("${spring.flyway.enabled:true}")
    private boolean flywayEnabled;

    @Override
    public void run(ApplicationArguments args) {
        if (!seedEnabled) {
            log.info("Seeder: company/payment-account seeding disabled via mpesa.seed-companies-on-startup=false.");
            return;
        }
        if (!schemaReadyForSeeding()) {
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
            // Start-up work has no company bound. Under row security it would see no payment
            // account and try to create one again, which the database refuses (2026-10-09,
            // production would not start). The account is read and written under its own
            // company, and a failure here never stops the application.
            try {
                if (company.getId() == null) {
                    upsertPaybillAccount(company, c);
                } else {
                    tenantRunner.runForTenant(company.getId(), "startup:payment-account-seed",
                            () -> upsertPaybillAccount(company, c));
                }
                log.info("Seeder: company {} ({}) active with default PAYBILL {}.",
                        seed.code(), seed.name(), c.shortCode());
            } catch (RuntimeException e) {
                log.error("Seeder: payment account of company {} not checked: {}", seed.code(), e.getMessage(), e);
            }
        }
    }

    private boolean schemaReadyForSeeding() {
        try {
            companyRepository.count();
            paymentAccountRepository.count();
            return true;
        } catch (InvalidDataAccessResourceUsageException e) {
            if (!flywayEnabled) {
                log.info("Seeder: company/payment-account tables are unavailable while Flyway is disabled; skipping bootstrap.");
                return false;
            }
            throw e;
        }
    }

    private Company upsertCompany(CompanySeed seed, boolean active) {
        // R-01: never clobber a company created via the API — existing companies
        // keep their name/alias/is_active state; the seeder only bootstraps new ones.
        return companyRepository.findByCode(seed.code()).map(existing -> {
            log.info("Seeder: company {} already exists — leaving name/alias/active unchanged.", existing.getCode());
            return existing;
        }).orElseGet(() -> {
            Company created = new Company();
            created.setCode(seed.code());
            created.setName(seed.name());
            created.setAlias(seed.alias());
            created.setIsActive(active);
            return companyRepository.save(created);
        });
    }

    private void upsertPaybillAccount(Company company, CompanyMpesaCredentialsResolver.EnvMpesaCredentials c) {
        // Create only. The database is the source of truth for payment accounts: one that
        // exists (seeded earlier, or added / re-keyed through the API) is never overwritten
        // from environment values at restart.
        if (paymentAccountRepository
                .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                        company.getCode(), PaymentAccountType.PAYBILL)
                .isPresent()) {
            return;
        }
        if (!paymentAccountRepository.findByProviderAndShortCodeAndIsActiveTrue("MPESA", c.shortCode()).isEmpty()) {
            log.error("Seeder: short code {} from the environment is already used by an active payment account; "
                    + "no account seeded for {}.", c.shortCode(), company.getCode());
            return;
        }
        PaymentAccount account = new PaymentAccount();

        account.setCompany(company);
        account.setProvider("MPESA");
        account.setAccountType(PaymentAccountType.PAYBILL);
        account.setShortCode(c.shortCode());
        // R-15: PAYBILL rows must leave account_reference NULL to satisfy the
        // V35 CHECK constraint chk_paybill_no_till_reference. PartyB resolution
        // for PAYBILL uses short_code (MpesaService.credentialsFor), so nothing
        // is lost by omitting the reference.
        account.setEncryptedConsumerKey(encryptionUtil.encrypt(c.consumerKey()));
        account.setEncryptedConsumerSecret(encryptionUtil.encrypt(c.consumerSecret()));
        account.setEncryptedPasskey(encryptionUtil.encrypt(c.passkey()));
        account.setIsDefault(true);
        account.setIsActive(true);
        paymentAccountRepository.save(account);

        // Registration for Daraja Pull is NOT attempted here. It belongs to
        // PaymentAccountStartupValidator, which runs once per boot and is gated by
        // mpesa.pull-registration.auto-on-startup. Doing it per seeded account would
        // re-scan and re-register every unregistered account once per company.
    }
}
