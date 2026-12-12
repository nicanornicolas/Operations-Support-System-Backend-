package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.CustomerRequest;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PPPoE customer creation: email, package and duration are optional. A customer created
 * without a duration has no service period and is refused by RADIUS until first renewed.
 */
class CustomerServiceCreateTest {

    private CustomerUserRepository customerUserRepository;
    private SubscriberRepository subscriberRepository;
    private RadiusUserService radiusUserService;
    private CustomerService customerService;
    private com.ikonex.ibs_api.customer.repository.PppoeAccountRepository pppoeAccountRepository;
    private com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository networkDeviceRepository;
    private SubscriptionService subscriptionService;

    @BeforeEach
    void setUp() {
        customerUserRepository = mock(CustomerUserRepository.class);
        subscriberRepository = mock(SubscriberRepository.class);
        radiusUserService = mock(RadiusUserService.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        CompanyAssignment companyAssignment = mock(CompanyAssignment.class);
        when(passwordEncoder.encode(any())).thenReturn("hash");
        when(companyAssignment.resolveForNewRecord(any())).thenReturn("CMP-ADR-001");
        when(companyAssignment.canonicalCode(any())).thenAnswer(call -> call.getArgument(0));
        pppoeAccountRepository = mock(com.ikonex.ibs_api.customer.repository.PppoeAccountRepository.class);
        pppoeSubscriptionRepository = mock(com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository.class);
        networkDeviceRepository = mock(com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository.class);
        subscriptionService = mock(SubscriptionService.class);
        // the repository assigns the row id on save
        when(customerUserRepository.save(any(CustomerUser.class))).thenAnswer(call -> {
            CustomerUser saved = call.getArgument(0);
            saved.setIdxno(7L);
            return saved;
        });
        customerService = new CustomerService(
                customerUserRepository, subscriberRepository, passwordEncoder, radiusUserService, companyAssignment,
                pppoeAccountRepository, pppoeSubscriptionRepository,
                mock(com.ikonex.ibs_api.customer.repository.PppoePackageRepository.class),
                networkDeviceRepository, subscriptionService);
    }

    private com.ikonex.ibs_api.networkdevice.entity.NetworkDevice router(String companyId) {
        var device = new com.ikonex.ibs_api.networkdevice.entity.NetworkDevice();
        device.setId(3L);
        device.setDeviceType("MIKROTIK");
        device.setActive(true);
        device.setIpAddress("10.8.1.11");
        device.setCompanyId(companyId);
        when(networkDeviceRepository.findById(3L)).thenReturn(Optional.of(device));
        return device;
    }

    @Test
    void createWithARouterOpensASuspendedPppoeAccountForThePaymentEngine() {
        router("CMP-ADR-001");
        CustomerRequest request = request();
        request.setNetworkDeviceId(3L);

        customerService.create(request);

        ArgumentCaptor<CustomerUser> user = ArgumentCaptor.forClass(CustomerUser.class);
        verify(customerUserRepository).save(user.capture());
        java.util.UUID customerId = java.util.UUID.fromString(user.getValue().getUserid());

        ArgumentCaptor<com.ikonex.ibs_api.customer.entity.PppoeAccount> account =
                ArgumentCaptor.forClass(com.ikonex.ibs_api.customer.entity.PppoeAccount.class);
        verify(pppoeAccountRepository).save(account.capture());
        assertEquals(customerId, account.getValue().getCustomerId());
        assertEquals("anwar.hassan", account.getValue().getUsername());
        assertEquals("10.8.1.11", account.getValue().getRouterIp());
        assertEquals("CMP-ADR-001", account.getValue().getCompanyId());
        assertEquals(com.ikonex.ibs_api.customer.enums.PppoeAccountStatus.SUSPENDED, account.getValue().getStatus());
        verify(radiusUserService).disableUser("anwar.hassan");
    }

    @Test
    void createRefusesARouterOfAnotherCompany() {
        router("CMP-BDK-001");
        CustomerRequest request = request();
        request.setNetworkDeviceId(3L);

        assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(ApiException.class, () -> customerService.create(request)).getStatus());
        verify(customerUserRepository, never()).save(any());
    }

    @Test
    void renewingAPppoeAccountGoesThroughTheSubscriptionEngine() {
        java.util.UUID customerId = java.util.UUID.randomUUID();
        CustomerUser user = CustomerUser.builder().username("anwar.hassan").userid(customerId.toString())
                .companyId("CMP-ADR-001").build();
        user.setIdxno(7L);
        var account = com.ikonex.ibs_api.customer.entity.PppoeAccount.builder().customerId(customerId)
                .status(com.ikonex.ibs_api.customer.enums.PppoeAccountStatus.SUSPENDED).build();
        when(customerUserRepository.findById(7L)).thenReturn(Optional.of(user));
        when(pppoeAccountRepository.findByCustomerIdxno(7L)).thenReturn(java.util.List.of(account));
        asSysadmin();
        try {
            // no package yet: nothing to renew
            assertEquals(HttpStatus.BAD_REQUEST,
                    assertThrows(ApiException.class, () -> customerService.renew(7L, 1, "months")).getStatus());

            var subscription = com.ikonex.ibs_api.customer.entity.PppoeSubscription.builder()
                    .customerId(customerId).packageId(java.util.UUID.randomUUID())
                    .status(com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus.EXPIRED).build();
            when(pppoeSubscriptionRepository.findByCustomerId(customerId)).thenReturn(java.util.List.of(subscription));

            customerService.renew(7L, 1, "months");

            verify(subscriptionService).renewOrReactivateSubscription(customerId);
            verify(radiusUserService, never()).createUser(any(), any(), any(), any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    private static void asSysadmin() {
        com.ikonex.ibs_api.security.jwt.UserPrincipal admin = com.ikonex.ibs_api.security.jwt.UserPrincipal.builder()
                .username("root").role("SYSADMIN").build();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(admin, null, java.util.List.of()));
    }

    private static CustomerRequest request() {
        CustomerRequest request = new CustomerRequest();
        request.setUsername("anwar.hassan");
        request.setPassword("secret1");
        request.setFirstname("Anwar");
        request.setLname("Hassan");
        request.setPhoneNumber("0712345678");
        request.setAcno("Westland 12");
        return request;
    }

    @Test
    void createsWithoutEmailPackageOrDurationAndRefusesUntilRenewed() {
        CustomerRequest request = request();
        request.setEmail("  ");

        customerService.create(request);

        ArgumentCaptor<CustomerUser> user = ArgumentCaptor.forClass(CustomerUser.class);
        verify(customerUserRepository).save(user.capture());
        assertNull(user.getValue().getEmail(), "a blank email must not be stored as an empty string");
        assertEquals("CMP-ADR-001", user.getValue().getCompanyId());

        ArgumentCaptor<Subscriber> sub = ArgumentCaptor.forClass(Subscriber.class);
        verify(subscriberRepository).save(sub.capture());
        assertEquals("", sub.getValue().getPackageName());
        assertNull(sub.getValue().getExpiryDate());
        assertFalse(sub.getValue().getIsSubActive());

        verify(radiusUserService).createUser(eq("anwar.hassan"), eq("secret1"), isNull(), isNull());
        verify(radiusUserService).disableUser("anwar.hassan");
    }

    @Test
    void createWithDurationStartsServiceAtOnce() {
        CustomerRequest request = request();
        request.setDuration(30);
        request.setUnit("days");

        customerService.create(request);

        ArgumentCaptor<Subscriber> sub = ArgumentCaptor.forClass(Subscriber.class);
        verify(subscriberRepository).save(sub.capture());
        assertNotNull(sub.getValue().getExpiryDate());
        assertTrue(sub.getValue().getIsSubActive());
        verify(radiusUserService, never()).disableUser(any());
    }

    @Test
    void createHonoursTheActiveAndLoginSwitches() {
        CustomerRequest request = request();
        request.setIsActive(false);
        request.setCanLogin(false);

        customerService.create(request);

        ArgumentCaptor<CustomerUser> user = ArgumentCaptor.forClass(CustomerUser.class);
        verify(customerUserRepository).save(user.capture());
        assertFalse(user.getValue().getIsActive());
        assertFalse(user.getValue().getCanLogin());
    }

    @Test
    void createRefusesMissingPasswordAndDuplicatePhone() {
        CustomerRequest noPassword = request();
        noPassword.setPassword(null);
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> customerService.create(noPassword)).getStatus());

        when(customerUserRepository.existsByPhoneNumber("0712345678")).thenReturn(true);
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ApiException.class, () -> customerService.create(request())).getStatus());
        verify(customerUserRepository, never()).save(any());
    }

    @Test
    void renewalStartsServiceForACustomerCreatedWithoutOne() {
        com.ikonex.ibs_api.security.jwt.UserPrincipal admin = com.ikonex.ibs_api.security.jwt.UserPrincipal.builder()
                .username("root").role("SYSADMIN").build();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(admin, null, java.util.List.of()));
        try {
            CustomerUser user = CustomerUser.builder().username("anwar.hassan").companyId("CMP-ADR-001").build();
            user.setIdxno(7L);
            Subscriber sub = Subscriber.builder().userIdxno(7L).packageName("").isSubActive(false).build();
            when(customerUserRepository.findById(7L)).thenReturn(Optional.of(user));
            when(subscriberRepository.findByUserIdxno(7L)).thenReturn(Optional.of(sub));

            customerService.renew(7L, 1, "months");

            assertTrue(sub.getIsSubActive());
            assertTrue(sub.getExpiryDate().isAfter(LocalDateTime.now().plusDays(27)));
            // re-creating the RADIUS user (password kept, no plan name) lifts the refusal
            verify(radiusUserService).createUser(eq("anwar.hassan"), isNull(), isNull(), any(LocalDateTime.class));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }
}
