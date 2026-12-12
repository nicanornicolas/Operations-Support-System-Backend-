package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.config.CompanyMpesaCredentialsResolver;
import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class MpesaServiceCredentialsTest {

    private PaymentAccountRepository paymentAccountRepository;
    private EncryptionUtil encryptionUtil;
    private CompanyMpesaCredentialsResolver credentialsResolver;
    private TriggerPaymentRepository triggerPaymentRepository;
    private PppoePaymentRepository pppoePaymentRepository;
    private MpesaService mpesaService;

    @BeforeEach
    void setUp() {
        paymentAccountRepository = mock(PaymentAccountRepository.class);
        encryptionUtil = mock(EncryptionUtil.class);
        credentialsResolver = mock(CompanyMpesaCredentialsResolver.class);
        when(credentialsResolver.isLegacyEnvFallbackEnabled()).thenReturn(true);
        triggerPaymentRepository = mock(TriggerPaymentRepository.class);
        pppoePaymentRepository = mock(PppoePaymentRepository.class);
        MpesaConfig mpesaConfig = new MpesaConfig();
        WebClient.Builder webClientBuilder = mock(WebClient.Builder.class);

        mpesaService = new MpesaService(mpesaConfig, webClientBuilder,
                paymentAccountRepository, encryptionUtil, credentialsResolver,
                triggerPaymentRepository, pppoePaymentRepository);

        when(encryptionUtil.decrypt(any())).thenAnswer(inv -> "decrypted:" + inv.getArgument(0));
    }

    private PaymentAccount account(String shortCode) {
        PaymentAccount account = new PaymentAccount();
        account.setId(UUID.randomUUID());
        account.setAccountType(PaymentAccountType.PAYBILL);
        account.setShortCode(shortCode);
        account.setAccountReference(shortCode);
        account.setEncryptedConsumerKey("ck");
        account.setEncryptedConsumerSecret("cs");
        account.setEncryptedPasskey("pk");
        return account;
    }

    @Test
    void prefersDatabaseAccountWhenPresent() {
        PaymentAccount account = account("522522");
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                eq("CMP-BSM-001"), eq(PaymentAccountType.PAYBILL)))
                .thenReturn(Optional.of(account));

        MpesaService.MpesaCredentials credentials = mpesaService.resolvePaymentCredentials("CMP-BSM-001");

        assertEquals("522522", credentials.shortCode());
        assertEquals("decrypted:ck", credentials.consumerKey());
        verify(credentialsResolver, never()).forCompany(any());
    }

    @Test
    void fallsBackToEnvCredentialsWhenNoDatabaseAccount() {
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                any(), any())).thenReturn(Optional.empty());
        when(credentialsResolver.forCompany("CMP-BSM-001")).thenReturn(Optional.of(
                new CompanyMpesaCredentialsResolver.EnvMpesaCredentials("522522", "bsmKey", "bsmSecret", "bsmPass")));

        MpesaService.MpesaCredentials credentials = mpesaService.resolvePaymentCredentials("CMP-BSM-001");

        assertEquals("522522", credentials.shortCode());
        assertEquals("bsmKey", credentials.consumerKey());
        assertEquals(PaymentAccountType.PAYBILL, credentials.accountType());
        verify(credentialsResolver).recordLegacyEnvFallbackUse("CMP-BSM-001");
    }

    @Test
    void skipsEnvTierWhenLegacyFallbackDisabled() {
        when(credentialsResolver.isLegacyEnvFallbackEnabled()).thenReturn(false);
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                any(), any())).thenReturn(Optional.empty());

        assertThrows(ApiException.class,
                () -> mpesaService.resolvePaymentCredentials("CMP-BSM-001"));
        verify(credentialsResolver, never()).forCompany(any());
        verify(credentialsResolver, never()).recordLegacyEnvFallbackUse(any());
    }

    @Test
    void failsClosedWhenCompanyHasNoCredentialsInsteadOfUsingDefaultCompany() {
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                any(), any())).thenReturn(Optional.empty());
        when(credentialsResolver.forCompany("CMP-BSM-001")).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class,
                () -> mpesaService.resolvePaymentCredentials("CMP-BSM-001"));
        assertTrue(ex.getMessage().contains("CMP-BSM-001"));

        // R-09: the payment must never silently land on another company's merchant.
        verify(credentialsResolver, never()).forCompany(eq("CMP-BDK-001"));
    }

    @Test
    void failsClosedInsteadOfDegradingToLegacyYamlFallback() {
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                any(), any())).thenReturn(Optional.empty());
        when(credentialsResolver.forCompany(any())).thenReturn(Optional.empty());

        assertThrows(ApiException.class,
                () -> mpesaService.resolvePaymentCredentials("CMP-BSM-001"));
    }

    @Test
    void failsClosedWhenNoCompanyContextIsProvided() {
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                any(), any())).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class,
                () -> mpesaService.resolvePaymentCredentials(null));
        assertTrue(ex.getMessage().contains("No company context"));
    }
}