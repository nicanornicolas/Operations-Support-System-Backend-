package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.dto.CompensationDtos;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.settings.repository.SystemSettingRepository;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerCompensationServiceTest {

    private final PppoeAccountRepository pppoeAccountRepository = mock(PppoeAccountRepository.class);
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository = mock(PppoeSubscriptionRepository.class);
    private final PppoePackageRepository pppoePackageRepository = mock(PppoePackageRepository.class);
    private final CustomerUserRepository customerUserRepository = mock(CustomerUserRepository.class);
    private final SystemSettingRepository systemSettingRepository = mock(SystemSettingRepository.class);
    private final ScopedQueryService scopedQueryService = mock(ScopedQueryService.class);
    private final RadiusUserService radiusUserService = mock(RadiusUserService.class);
    private final SmsService smsService = mock(SmsService.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);

    private CustomerCompensationService service() {
        return new CustomerCompensationService(pppoeAccountRepository, pppoeSubscriptionRepository,
                pppoePackageRepository, customerUserRepository,
                systemSettingRepository, scopedQueryService, radiusUserService, smsService, auditLogService);
    }

    private static final long DEVICE_ID = 9L;
    private static final String SCOPE = "CMP-BSM-001";

    @Test
    void previewCountsSubscriptionsAndCeilsToWholeDays() {
        authAs("ops1", "01");
        when(scopedQueryService.resolveEffectiveCompanyScope(null)).thenReturn(SCOPE);

        PppoeAccount account = account(SCOPE);
        when(pppoeAccountRepository.findByNetworkDeviceIdAndCompanyId(DEVICE_ID, SCOPE))
                .thenReturn(List.of(account));
        when(pppoeSubscriptionRepository.findByAccountIdInAndStatusAndExpiryDateGreaterThan(
                any(), eq(PppoeSubscriptionStatus.ACTIVE), any()))
                .thenReturn(List.of(subscription(account)));

        CompensationDtos.CompensationPreview preview = service().preview(null, DEVICE_ID, 30);

        assertEquals(1, preview.affectedSubscriptions());
        assertEquals(2, preview.extensionDays());
    }

    @Test
    void executeExtendsExpiryAndResynchronisesRadiusAndWritesSms() {
        authAs("ops1", "01");
        when(scopedQueryService.resolveEffectiveCompanyScope(null)).thenReturn(SCOPE);

        PppoeAccount account = account(SCOPE);
        PppoeSubscription sub = subscription(account);

        when(pppoeAccountRepository.findByNetworkDeviceIdAndCompanyId(DEVICE_ID, SCOPE))
                .thenReturn(List.of(account));
        when(pppoeSubscriptionRepository.findByAccountIdInAndStatusAndExpiryDateGreaterThan(
                any(), eq(PppoeSubscriptionStatus.ACTIVE), any()))
                .thenReturn(List.of(sub));

        PppoePackage pkg = PppoePackage.builder()
                .name("10M")
                .mikrotikRateLimit("10M/10M")
                .idleTimeoutSeconds(300)
                .dataCapMb(50L)
                .loginTimeWindow("All")
                .acctInterimIntervalSeconds(300)
                .build();
        UUID pkgId = UUID.randomUUID();
        sub.setPackageId(pkgId);

        when(pppoePackageRepository.findById(pkgId)).thenReturn(Optional.of(pkg));
        when(customerUserRepository.findById(sub.getCustomerIdxno()))
                .thenReturn(Optional.of(CustomerUser.builder().phoneNumber("0712345678").build()));

        when(smsService.enqueue(any())).thenReturn(Optional.of(
                com.ikonex.ibs_api.customer.entity.SmsMessage.builder().build()));

        CompensationDtos.CompensationResult result = service().execute(
                new CompensationDtos.BulkCompensationRequest(null, DEVICE_ID, 6, "Fiber cut", true));

        assertEquals(1, result.affectedSubscriptions());
        assertEquals(1, result.extensionDays());
        assertEquals(1, result.notified());
        assertEquals(LocalDate.of(2026, 10, 2), sub.getExpiryDate());

        verify(radiusUserService).updateUserPlan(
                eq("user1"),
                eq("10M/10M"),
                eq(LocalDate.of(2026, 10, 2).atStartOfDay(BusinessTime.EAT_ZONE).toLocalDateTime()),
                isNull(),
                eq(300),
                eq(50),
                eq("All"),
                eq(300));

        ArgumentCaptor<SmsService.SmsRequest> smsCaptor = ArgumentCaptor.forClass(SmsService.SmsRequest.class);
        verify(smsService).enqueue(smsCaptor.capture());
        assertEquals("OUTAGE_COMPENSATION", smsCaptor.getValue().templateCode());
        assertEquals(SCOPE, smsCaptor.getValue().companyCode());
        assertEquals("0712345678", smsCaptor.getValue().phone());
    }

    @Test
    void crossCompanyDeviceAccountsAreRejected() {
        authAs("ops1", "01");
        when(scopedQueryService.resolveEffectiveCompanyScope(null)).thenReturn(SCOPE);

        PppoeAccount foreign = account("CMP-ADR-001");
        when(pppoeAccountRepository.findByNetworkDeviceIdAndCompanyId(DEVICE_ID, SCOPE))
                .thenReturn(List.of(foreign));

        assertThrows(ApiException.class, () -> service().preview(null, DEVICE_ID, 6));
    }

    @Test
    void invalidInputIsRejected() {
        authAs("ops1", "01");

        assertThrows(ApiException.class, () -> service().preview(null, null, 6));
        assertThrows(ApiException.class, () -> service().preview(null, DEVICE_ID, 0));
        assertThrows(ApiException.class, () -> service().preview(1L, DEVICE_ID, 6));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authAs(String username, String role) {
        UserPrincipal principal = UserPrincipal.builder().username(username).role(role).build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null));
    }

    private PppoeAccount account(String companyId) {
        return PppoeAccount.builder()
                .id(UUID.randomUUID())
                .customerId(UUID.randomUUID())
                .username("user1")
                .companyId(companyId)
                .networkDeviceId(DEVICE_ID)
                .build();
    }

    private PppoeSubscription subscription(PppoeAccount account) {
        return PppoeSubscription.builder()
                .id(UUID.randomUUID())
                .customerIdxno(42L)
                .account(account)
                .status(PppoeSubscriptionStatus.ACTIVE)
                .expiryDate(LocalDate.of(2026, 10, 1))
                .build();
    }
}