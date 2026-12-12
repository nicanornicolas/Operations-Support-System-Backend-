package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.SmsService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SmsScheduler.send queues one SMS per notification keyed on users.idxno, and queues
 * nothing when the phone cannot be resolved. Sending is the dispatcher's job.
 */
class SmsSchedulerTest {

    private final PppoeSubscriptionRepository subscriptionRepository = mock(PppoeSubscriptionRepository.class);
    private final CustomerRepository customerRepository = mock(CustomerRepository.class);
    private final CustomerUserRepository customerUserRepository = mock(CustomerUserRepository.class);
    private final SmsService smsService = mock(SmsService.class);

    private SmsScheduler scheduler() {
        return new SmsScheduler(subscriptionRepository, customerRepository,
                customerUserRepository, smsService,
                com.ikonex.ibs_api.platform.tenancy.TestTenantRunners.of());
    }

    @Test
    void sendPersistsSmsMessageWithCustomerIdxnoPhoneAndCompany() {
        PppoeSubscription subscription = PppoeSubscription.builder()
                .id(UUID.randomUUID())
                .customerIdxno(42L)
                .customerId(UUID.randomUUID())
                .build();
        CustomerUser user = CustomerUser.builder()
                .idxno(42L)
                .username("cust1")
                .companyId("CMP-A")
                .phoneNumber("0700111222")
                .build();
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(user));
        Customer legacy = Customer.builder()
                .idxno(9L)
                .username("cust1")
                .phoneNumber("0700000000")
                .build();
        when(customerRepository.findByUsername("cust1")).thenReturn(Optional.of(legacy));

        scheduler().send(subscription, "Final Warning", "your internet expires soon");

        SmsService.SmsRequest queued = queued();
        assertEquals(42L, queued.customerIdxno());
        assertEquals("0700000000", queued.phone());
        assertEquals("CMP-A", queued.companyCode());
        assertEquals("Final Warning", queued.templateCode());
        assertEquals("your internet expires soon", queued.content());
        assertEquals("pppoe-expiry:" + subscription.getId() + ":Final Warning:" + java.time.LocalDate.now(),
                queued.dedupeKey());
    }

    @Test
    void sendFallsBackToCustomerUserPhoneWhenLegacyPhoneMissing() {
        PppoeSubscription subscription = PppoeSubscription.builder()
                .id(UUID.randomUUID())
                .customerIdxno(42L)
                .customerId(UUID.randomUUID())
                .build();
        CustomerUser user = CustomerUser.builder()
                .idxno(42L)
                .username("cust1")
                .companyId("CMP-B")
                .phoneNumber("0744555666")
                .build();
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(user));
        when(customerRepository.findByUsername("cust1")).thenReturn(Optional.empty());

        scheduler().send(subscription, "Renewal Reminder", "renew soon");

        assertEquals("0744555666", queued().phone());
        assertEquals("CMP-B", queued().companyCode());
    }

    @Test
    void sendFallsBackToLegacyCustomerCompanyWhenUserCompanyMissing() {
        PppoeSubscription subscription = PppoeSubscription.builder()
                .id(UUID.randomUUID())
                .customerIdxno(42L)
                .customerId(UUID.randomUUID())
                .build();
        CustomerUser user = CustomerUser.builder()
                .idxno(42L)
                .username("cust1")
                .companyId(null)
                .phoneNumber("0700111222")
                .build();
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(user));
        Customer legacy = Customer.builder()
                .idxno(9L)
                .username("cust1")
                .phoneNumber("0700000000")
                .companyId("CMP-LEGACY")
                .build();
        when(customerRepository.findByUsername("cust1")).thenReturn(Optional.of(legacy));

        scheduler().send(subscription, "Renewal Reminder", "renew soon");

        assertEquals("CMP-LEGACY", queued().companyCode());
        assertEquals("0700000000", queued().phone());
    }

    @Test
    void sendSkipsWriteAndProviderCallWhenPhoneMissing() {
        PppoeSubscription subscription = PppoeSubscription.builder()
                .id(UUID.randomUUID())
                .customerIdxno(42L)
                .customerId(UUID.randomUUID())
                .build();
        CustomerUser user = CustomerUser.builder()
                .idxno(42L)
                .username("cust1")
                .phoneNumber(null)
                .build();
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(user));
        when(customerRepository.findByUsername("cust1")).thenReturn(Optional.empty());

        scheduler().send(subscription, "Service Suspension", "service suspended");

        verify(smsService, never()).enqueue(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void sendSkipsWriteWhenNoCustomerUserResolves() {
        PppoeSubscription subscription = PppoeSubscription.builder()
                .id(UUID.randomUUID())
                .customerIdxno(null)
                .customerId(UUID.randomUUID())
                .build();
        when(customerUserRepository.findByUserid(subscription.getCustomerId().toString()))
                .thenReturn(Optional.empty());

        scheduler().send(subscription, "Final Warning", "message");

        verify(smsService, never()).enqueue(org.mockito.ArgumentMatchers.any());
    }

    private SmsService.SmsRequest queued() {
        ArgumentCaptor<SmsService.SmsRequest> captor = ArgumentCaptor.forClass(SmsService.SmsRequest.class);
        verify(smsService).enqueue(captor.capture());
        return captor.getValue();
    }
}
