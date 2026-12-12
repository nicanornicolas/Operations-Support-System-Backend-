package com.ikonex.ibs_api.settings.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.notification.entity.NotificationProvider;
import com.ikonex.ibs_api.notification.repository.NotificationProviderRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.settings.dto.SettingsDto;
import com.ikonex.ibs_api.settings.entity.SystemSetting;
import com.ikonex.ibs_api.settings.repository.SystemSettingRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SettingsCatalogServiceTest {

    private final SystemSettingRepository systemSettingRepository = mock(SystemSettingRepository.class);
    private final PaymentAccountRepository paymentAccountRepository = mock(PaymentAccountRepository.class);
    private final NotificationProviderRepository notificationProviderRepository = mock(NotificationProviderRepository.class);
    private final AesEncryptionUtil aesEncryptionUtil = mock(AesEncryptionUtil.class);
    private final MpesaService mpesaService = mock(MpesaService.class);

    private SettingsCatalogService service() {
        return new SettingsCatalogService(systemSettingRepository, paymentAccountRepository,
                notificationProviderRepository, aesEncryptionUtil, mpesaService);
    }

    @Test
    void catalogAggregatesGatewaysProvidersAndMaskedSecrets() {
        Company company = new Company();
        company.setCode("CMP-BSM-001");
        company.setName("Beesmart");

        PaymentAccount account = PaymentAccount.builder()
                .company(company)
                .provider("Safaricom")
                .accountType(PaymentAccountType.PAYBILL)
                .shortCode("174379")
                .encryptedConsumerKey("enc")
                .isActive(true)
                .build();

        NotificationProvider provider = NotificationProvider.builder()
                .idxno(1L)
                .providerName("Africa's Talking")
                .channel("SMS")
                .isActive(true)
                .build();

        SystemSetting secret = SystemSetting.builder()
                .key("integrations.webhooks.signing-secret")
                .value("enc-secret")
                .valueType("SECRET")
                .isSecret(true)
                .description("Webhook HMAC secret")
                .build();

        when(paymentAccountRepository.findAll()).thenReturn(List.of(account));
        when(notificationProviderRepository.findAll()).thenReturn(List.of(provider));
        when(systemSettingRepository.findAll()).thenReturn(List.of(secret));
        when(aesEncryptionUtil.decrypt("enc-secret")).thenReturn("abcd-secret");

        SettingsDto.SettingsCatalogResponse catalog = service().catalog();

        assertEquals(1, catalog.gateways().size());
        SettingsDto.GatewayStatus gateway = catalog.gateways().get(0);
        assertEquals("CMP-BSM-001", gateway.companyCode());
        assertEquals("PAYBILL", gateway.accountType());
        assertTrue(gateway.active());

        assertEquals(1, catalog.providers().size());
        assertEquals("SMS", catalog.providers().get(0).channel());

        SettingsDto.AppSettingValue setting = catalog.settings().get("integrations.webhooks.signing-secret");
        assertTrue(setting.isSecret());
        assertTrue(setting.configured());
        assertEquals("••••••••cret", setting.value());
    }

    @Test
    void boolSettingRejectsNonBooleanValue() {
        SystemSetting setting = SystemSetting.builder()
                .key("outage.compensation.notify-by-default")
                .value("true")
                .valueType("BOOL")
                .build();
        when(systemSettingRepository.findById(setting.getKey())).thenReturn(Optional.of(setting));
        authAs("admin1");

        assertThrows(ApiException.class, () -> service().update(setting.getKey(), "sometimes"));
        verify(systemSettingRepository, never()).save(any());
    }

    @Test
    void secretSettingIsEncryptedOnWrite() {
        SystemSetting setting = SystemSetting.builder()
                .key("integrations.webhooks.signing-secret")
                .value(null)
                .valueType("SECRET")
                .isSecret(true)
                .build();
        when(systemSettingRepository.findById(setting.getKey())).thenReturn(Optional.of(setting));
        when(aesEncryptionUtil.encrypt("raw-secret")).thenReturn("cipher");
        when(systemSettingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        authAs("admin1");

        service().update(setting.getKey(), "raw-secret");

        verify(systemSettingRepository).save(setting);
        assertEquals("cipher", setting.getValue());
    }

    @Test
    void unknownKeyIs404() {
        when(systemSettingRepository.findById("nope")).thenReturn(Optional.empty());
        authAs("admin1");

        assertThrows(ApiException.class, () -> service().item("nope"));
    }

    @Test
    void testDarajaReportsOkWhenTokenIssued() {
        SettingsDto.GatewayTestResponse test = service().testDaraja("CMP-BSM-001");

        assertTrue(test.ok());
        verify(mpesaService).getAccessTokenForCompany("CMP-BSM-001");
    }

    @Test
    void testDarajaFailureReportsNotConfiguredWithoutThrowing() {
        when(mpesaService.getAccessTokenForCompany("CMP-BSM-001")).thenThrow(
                new RuntimeException("M-Pesa credentials missing for CMP-BSM-001"));

        SettingsDto.GatewayTestResponse test = service().testDaraja("CMP-BSM-001");

        assertFalse(test.ok());
        assertTrue(test.message().contains("Not configured"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authAs(String username) {
        UserPrincipal principal = UserPrincipal.builder().username(username).role("01").build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null));
    }
}