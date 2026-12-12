package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.AssignPackageRequest;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Package assignment and renewal: what a router that cannot be reached, or a withdrawn package, does. */
class SubscriptionServiceTest {

    private final UUID customerId = UUID.randomUUID();
    private final UUID packageId = UUID.randomUUID();

    private PppoeSubscriptionRepository subscriptionRepository;
    private PppoePackageRepository packageRepository;
    private PppoeAccountRepository accountRepository;
    private MikrotikService mikrotikService;
    private RadiusUserService radiusUserService;
    private SubscriptionService service;
    private PppoeAccount account;
    private PppoePackage pppoePackage;

    @BeforeEach
    void setUp() {
        subscriptionRepository = mock(PppoeSubscriptionRepository.class);
        packageRepository = mock(PppoePackageRepository.class);
        accountRepository = mock(PppoeAccountRepository.class);
        mikrotikService = mock(MikrotikService.class);
        radiusUserService = mock(RadiusUserService.class);
        CustomerUserRepository customerUserRepository = mock(CustomerUserRepository.class);
        service = new SubscriptionService(subscriptionRepository, packageRepository, accountRepository,
                mikrotikService, radiusUserService, customerUserRepository, mock(CompanyAccess.class));

        CustomerUser customer = new CustomerUser();
        customer.setIdxno(7L);
        when(customerUserRepository.findByUserid(customerId.toString())).thenReturn(Optional.of(customer));

        account = PppoeAccount.builder().id(UUID.randomUUID()).customerId(customerId).username("jane")
                .routerIp("10.8.1.11").status(PppoeAccountStatus.SUSPENDED).isActive(false).build();
        when(accountRepository.existsByCustomerId(customerId)).thenReturn(true);
        when(accountRepository.findByCustomerId(customerId)).thenReturn(List.of(account));

        pppoePackage = PppoePackage.builder().id(packageId).name("Home 10").durationDays(30)
                .mikrotikRateLimit("10M/10M").isActive(true).build();
        when(packageRepository.findById(packageId)).thenReturn(Optional.of(pppoePackage));
    }

    private AssignPackageRequest assignRequest() {
        AssignPackageRequest request = new AssignPackageRequest();
        request.setCustomerId(customerId);
        request.setPackageId(packageId);
        return request;
    }

    @Test
    void assigningAPackageSucceedsWhenTheRouterCannotBeReached() {
        doThrow(new RuntimeException("Failed to connect to MikroTik at 10.8.1.11:8728"))
                .when(mikrotikService).disconnectUser(account);

        service.assignPackage(assignRequest());

        verify(subscriptionRepository).save(any(PppoeSubscription.class));
        verify(radiusUserService).enableUser("jane");
        assertEquals(PppoeAccountStatus.ACTIVE, account.getStatus());
    }

    @Test
    void aWithdrawnPackageCannotBeAssigned() {
        pppoePackage.setIsActive(false);

        ApiException ex = assertThrows(ApiException.class, () -> service.assignPackage(assignRequest()));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        verify(subscriptionRepository, never()).save(any());
    }

    @Test
    void renewingSucceedsWhenTheRouterCannotBeReachedAndLiftsTheRefusal() {
        PppoeSubscription subscription = PppoeSubscription.builder().id(UUID.randomUUID()).customerId(customerId)
                .account(account).packageId(packageId).startDate(LocalDate.now().minusDays(40))
                .expiryDate(LocalDate.now().minusDays(10)).status(PppoeSubscriptionStatus.EXPIRED)
                .createdAt(LocalDateTime.now().minusDays(40)).build();
        when(subscriptionRepository.findByCustomerId(customerId)).thenReturn(List.of(subscription));
        doThrow(new RuntimeException("Failed to connect to MikroTik at 10.8.1.11:8728"))
                .when(mikrotikService).disconnectUser(account);

        service.renewOrReactivateSubscription(customerId);

        assertEquals(LocalDate.now().plusDays(30), subscription.getExpiryDate());
        assertEquals(PppoeSubscriptionStatus.ACTIVE, subscription.getStatus());
        verify(radiusUserService).enableUser("jane");
    }
}
