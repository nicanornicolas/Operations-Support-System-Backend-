package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Lifting a suspension gives back a paid period; it never starts service on its own. */
class PppoeAccountServiceTest {

    private PppoeAccountRepository accountRepository;
    private PppoeSubscriptionRepository subscriptionRepository;
    private RadiusUserService radiusUserService;
    private PppoeAccountService service;
    private PppoeAccount account;

    @BeforeEach
    void setUp() {
        accountRepository = mock(PppoeAccountRepository.class);
        subscriptionRepository = mock(PppoeSubscriptionRepository.class);
        radiusUserService = mock(RadiusUserService.class);
        service = new PppoeAccountService(accountRepository, subscriptionRepository,
                mock(CustomerUserRepository.class), mock(NetworkDeviceRepository.class), mock(MikrotikService.class),
                radiusUserService, mock(AesEncryptionUtil.class), mock(PasswordEncoder.class),
                mock(CompanyAssignment.class), mock(CompanyAccess.class));

        account = PppoeAccount.builder().id(UUID.randomUUID()).customerId(UUID.randomUUID()).username("jane")
                .status(PppoeAccountStatus.SUSPENDED).isActive(false).build();
        when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));

        UserPrincipal user = UserPrincipal.builder().username("tester").role("SYSADMIN").build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anAccountWithNoRunningSubscriptionIsNotActivated() {
        when(subscriptionRepository.findByAccountIdInAndStatusAndExpiryDateGreaterThan(any(), any(), any()))
                .thenReturn(List.of());

        ApiException ex = assertThrows(ApiException.class, () -> service.activateAccount(account.getId()));

        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals(PppoeAccountStatus.SUSPENDED, account.getStatus());
        verify(radiusUserService, never()).enableUser(anyString());
    }

    @Test
    void anAccountWithARunningSubscriptionIsActivated() {
        when(subscriptionRepository.findByAccountIdInAndStatusAndExpiryDateGreaterThan(any(), any(), any()))
                .thenReturn(List.of(new PppoeSubscription()));

        service.activateAccount(account.getId());

        assertEquals(PppoeAccountStatus.ACTIVE, account.getStatus());
        verify(radiusUserService).enableUser("jane");
    }
}
