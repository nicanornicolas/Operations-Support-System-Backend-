package com.ikonex.ibs_api.paymentintegration.config;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class CompanyPaymentAccountSeederTest {

    private CompanyPaymentAccountSeeder seeder(CompanyRepository companyRepository,
                                               PaymentAccountRepository paymentAccountRepository,
                                               EncryptionUtil encryptionUtil,
                                               CompanyMpesaCredentialsResolver resolver) {
        CompanyPaymentAccountSeeder seeder = new CompanyPaymentAccountSeeder(
                companyRepository, paymentAccountRepository, encryptionUtil, resolver,
                com.ikonex.ibs_api.platform.tenancy.TestTenantRunners.of());
        ReflectionTestUtils.setField(seeder, "seedEnabled", true);
        return seeder;
    }

    @Test
    void seedsActiveCompanyAndPaybillAccountFromRealEnvCredentials() {
        CompanyRepository companyRepository = mock(CompanyRepository.class);
        PaymentAccountRepository paymentAccountRepository = mock(PaymentAccountRepository.class);
        EncryptionUtil encryptionUtil = mock(EncryptionUtil.class);
        CompanyMpesaCredentialsResolver resolver = mock(CompanyMpesaCredentialsResolver.class);

        Company company = new Company();
        company.setCode("CMP-BDK-001");
        when(companyRepository.findByCode("CMP-BDK-001")).thenReturn(Optional.of(company));
        when(companyRepository.save(any(Company.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                anyString(), any())).thenReturn(Optional.empty());
        when(paymentAccountRepository.save(any(PaymentAccount.class))).thenAnswer(inv -> inv.getArgument(0));
        when(encryptionUtil.encrypt(anyString())).thenAnswer(inv -> "enc:" + inv.getArgument(0));
        when(resolver.forCompany("CMP-BDK-001")).thenReturn(Optional.of(
                new CompanyMpesaCredentialsResolver.EnvMpesaCredentials("4328053", "k", "s", "p")));

        CompanyPaymentAccountSeeder seeder = seeder(
                companyRepository, paymentAccountRepository, encryptionUtil, resolver);
        seeder.run(null);

        assertTrue(company.getIsActive());
        verify(paymentAccountRepository).save(argThat(acc ->
                acc.getAccountType() == PaymentAccountType.PAYBILL
                        && "4328053".equals(acc.getShortCode())
                        && acc.getAccountReference() == null
                        && acc.getIsDefault()
                        && acc.getIsActive()));
    }

    @Test
    void leavesNewCompanyInactiveWhenEnvCredentialsArePlaceholders() {
        CompanyRepository companyRepository = mock(CompanyRepository.class);
        PaymentAccountRepository paymentAccountRepository = mock(PaymentAccountRepository.class);
        EncryptionUtil encryptionUtil = mock(EncryptionUtil.class);
        CompanyMpesaCredentialsResolver resolver = mock(CompanyMpesaCredentialsResolver.class);

        when(companyRepository.findByCode("CMP-BST-001")).thenReturn(Optional.empty());
        when(companyRepository.save(any(Company.class))).thenAnswer(inv -> inv.getArgument(0));
        when(resolver.forCompany("CMP-BST-001")).thenReturn(Optional.empty());

        CompanyPaymentAccountSeeder seeder = seeder(
                companyRepository, paymentAccountRepository, encryptionUtil, resolver);
        seeder.run(null);

        org.mockito.ArgumentCaptor<Company> captor = org.mockito.ArgumentCaptor.forClass(Company.class);
        verify(companyRepository, atLeastOnce()).save(captor.capture());
        Company bsm = captor.getAllValues().stream()
                .filter(c -> "CMP-BST-001".equals(c.getCode()))
                .findFirst()
                .orElse(null);
        assertNotNull(bsm, "bootstrap company CMP-BST-001 should have been created");
        assertFalse(Boolean.TRUE.equals(bsm.getIsActive()));
        verify(paymentAccountRepository, never()).save(any(PaymentAccount.class));
    }

    @Test
    void doesNotClobberExistingCompanyCreatedViaApi() {
        CompanyRepository companyRepository = mock(CompanyRepository.class);
        PaymentAccountRepository paymentAccountRepository = mock(PaymentAccountRepository.class);
        EncryptionUtil encryptionUtil = mock(EncryptionUtil.class);
        CompanyMpesaCredentialsResolver resolver = mock(CompanyMpesaCredentialsResolver.class);

        Company company = new Company();
        company.setCode("CMP-BDK-001");
        company.setName("Custom Bedak Name");
        company.setAlias("CUSTOM");
        company.setIsActive(true);
        when(companyRepository.findByCode("CMP-BDK-001")).thenReturn(Optional.of(company));
        when(paymentAccountRepository.save(any(PaymentAccount.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                anyString(), any())).thenReturn(Optional.empty());
        when(encryptionUtil.encrypt(anyString())).thenAnswer(inv -> "enc:" + inv.getArgument(0));
        when(resolver.forCompany("CMP-BDK-001")).thenReturn(Optional.of(
                new CompanyMpesaCredentialsResolver.EnvMpesaCredentials("4328053", "k", "s", "p")));

        CompanyPaymentAccountSeeder seeder = seeder(
                companyRepository, paymentAccountRepository, encryptionUtil, resolver);
        seeder.run(null);

        assertEquals("Custom Bedak Name", company.getName());
        assertEquals("CUSTOM", company.getAlias());
        verify(companyRepository, never()).save(company);
    }

    @Test
    void neverOverwritesAnExistingAccountAcrossBoots() {
        CompanyRepository companyRepository = mock(CompanyRepository.class);
        PaymentAccountRepository paymentAccountRepository = mock(PaymentAccountRepository.class);
        EncryptionUtil encryptionUtil = mock(EncryptionUtil.class);
        CompanyMpesaCredentialsResolver resolver = mock(CompanyMpesaCredentialsResolver.class);

        Company company = new Company();
        company.setCode("CMP-ADR-001");
        when(companyRepository.findByCode("CMP-ADR-001")).thenReturn(Optional.of(company));
        when(companyRepository.save(any(Company.class))).thenAnswer(inv -> inv.getArgument(0));
        when(encryptionUtil.encrypt(anyString())).thenAnswer(inv -> "enc:" + inv.getArgument(0));

        PaymentAccount existing = new PaymentAccount();
        existing.setId(UUID.randomUUID());
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                anyString(), any())).thenReturn(Optional.of(existing));
        when(paymentAccountRepository.save(any(PaymentAccount.class))).thenAnswer(inv -> inv.getArgument(0));
        when(resolver.forCompany("CMP-ADR-001")).thenReturn(Optional.of(
                new CompanyMpesaCredentialsResolver.EnvMpesaCredentials("174379", "k", "s", "p")));

        CompanyPaymentAccountSeeder seeder = seeder(
                companyRepository, paymentAccountRepository, encryptionUtil, resolver);
        seeder.run(null);
        seeder.run(null);

        // the database is the source of truth: an existing account is never rewritten from the environment
        verify(paymentAccountRepository, never()).save(any(PaymentAccount.class));
        assertNull(existing.getShortCode());
    }
}