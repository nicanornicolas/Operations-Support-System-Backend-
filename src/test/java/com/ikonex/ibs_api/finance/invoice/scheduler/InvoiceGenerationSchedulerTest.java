package com.ikonex.ibs_api.finance.invoice.scheduler;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.finance.invoice.entity.Invoice;
import com.ikonex.ibs_api.finance.invoice.repository.InvoiceRepository;
import com.ikonex.ibs_api.platform.tenancy.TestTenantRunners;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InvoiceGenerationSchedulerTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private final PppoeSubscriptionRepository subscriptionRepository = mock(PppoeSubscriptionRepository.class);
    private final PppoePackageRepository packageRepository = mock(PppoePackageRepository.class);
    private final InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
    private final CustomerRepository customerRepository = mock(CustomerRepository.class);

    private InvoiceGenerationScheduler scheduler() {
        return new InvoiceGenerationScheduler(subscriptionRepository, packageRepository,
                invoiceRepository, customerRepository,
                TestTenantRunners.of(TestTenantRunners.company(TENANT, "CMP-A")),
                new TransactionTemplate(mock(PlatformTransactionManager.class)));
    }

    private PppoeSubscription activeSub(UUID id, PppoeAccount account, UUID packageId, LocalDate expiry) {
        return PppoeSubscription.builder()
                .id(id)
                .customerId(UUID.randomUUID())
                .customerIdxno(42L)
                .account(account)
                .packageId(packageId)
                .status(PppoeSubscriptionStatus.ACTIVE)
                .startDate(LocalDate.now().minusDays(10))
                .expiryDate(expiry)
                .build();
    }

    private PppoePackage pricedPkg(UUID id) {
        PppoePackage p = new PppoePackage();
        p.setId(id);
        p.setName("Home 30");
        p.setPrice(new BigDecimal("2500.00"));
        p.setDurationDays(30);
        return p;
    }

    @Test
    void generatesInvoiceForActivePricedSubscriptionSevenDaysOut() {
        UUID subId = UUID.randomUUID();
        UUID pkgId = UUID.randomUUID();
        PppoeAccount account = new PppoeAccount();
        account.setId(UUID.randomUUID());
        account.setCompanyId("CMP-A");
        LocalDate due = LocalDate.now().plusDays(7);
        PppoeSubscription sub = activeSub(subId, account, pkgId, due);

        when(subscriptionRepository.findByExpiryDateAndStatusAndTenantId(due, PppoeSubscriptionStatus.ACTIVE, TENANT))
                .thenReturn(List.of(sub));
        when(packageRepository.findById(pkgId)).thenReturn(Optional.of(pricedPkg(pkgId)));
        when(invoiceRepository.existsBySubscriptionIdAndDueDate(subId, due)).thenReturn(false);

        scheduler().generateProFormaInvoices();

        ArgumentCaptor<Invoice> captor = ArgumentCaptor.forClass(Invoice.class);
        verify(invoiceRepository).save(captor.capture());
        Invoice saved = captor.getValue();
        assertEquals("CMP-A", saved.getCompanyId());
        assertEquals(sub.getCustomerId(), saved.getCustomerId());
        assertEquals(pkgId, saved.getPackageId());
        assertEquals(new BigDecimal("2500.00"), saved.getAmount());
        assertEquals(due, saved.getDueDate());
        assertEquals("UNPAID", saved.getStatus());
        assertTrue(saved.getInvoiceNumber().startsWith("INV-"));
    }

    @Test
    void cancelledSubscriptionsProduceNoInvoice() {
        LocalDate due = LocalDate.now().plusDays(7);

        when(subscriptionRepository.findByExpiryDateAndStatusAndTenantId(due, PppoeSubscriptionStatus.ACTIVE, TENANT))
                .thenReturn(List.of());
        scheduler().generateProFormaInvoices();
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    void skipsNullPricePackage() {
        UUID subId = UUID.randomUUID();
        UUID pkgId = UUID.randomUUID();
        PppoeAccount account = new PppoeAccount();
        account.setId(UUID.randomUUID());
        account.setCompanyId("CMP-A");
        LocalDate due = LocalDate.now().plusDays(7);
        PppoeSubscription sub = activeSub(subId, account, pkgId, due);

        when(subscriptionRepository.findByExpiryDateAndStatusAndTenantId(due, PppoeSubscriptionStatus.ACTIVE, TENANT))
                .thenReturn(List.of(sub));
        PppoePackage noPrice = pricedPkg(pkgId);
        noPrice.setPrice(null);
        when(packageRepository.findById(pkgId)).thenReturn(Optional.of(noPrice));
        when(invoiceRepository.existsBySubscriptionIdAndDueDate(subId, due)).thenReturn(false);

        scheduler().generateProFormaInvoices();
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    void skipsAlreadyExistingInvoice() {
        UUID subId = UUID.randomUUID();
        UUID pkgId = UUID.randomUUID();
        PppoeAccount account = new PppoeAccount();
        account.setId(UUID.randomUUID());
        account.setCompanyId("CMP-A");
        LocalDate due = LocalDate.now().plusDays(7);
        PppoeSubscription sub = activeSub(subId, account, pkgId, due);

        when(subscriptionRepository.findByExpiryDateAndStatusAndTenantId(due, PppoeSubscriptionStatus.ACTIVE, TENANT))
                .thenReturn(List.of(sub));
        when(invoiceRepository.existsBySubscriptionIdAndDueDate(subId, due)).thenReturn(true);

        scheduler().generateProFormaInvoices();
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    void skipsBlankCompany() {
        UUID subId = UUID.randomUUID();
        UUID pkgId = UUID.randomUUID();
        PppoeAccount account = new PppoeAccount();
        account.setId(UUID.randomUUID());
        LocalDate due = LocalDate.now().plusDays(7);
        PppoeSubscription sub = activeSub(subId, account, pkgId, due);

        when(subscriptionRepository.findByExpiryDateAndStatusAndTenantId(due, PppoeSubscriptionStatus.ACTIVE, TENANT))
                .thenReturn(List.of(sub));
        when(packageRepository.findById(pkgId)).thenReturn(Optional.of(pricedPkg(pkgId)));
        when(invoiceRepository.existsBySubscriptionIdAndDueDate(subId, due)).thenReturn(false);
        when(customerRepository.findByCustomerId(sub.getCustomerId())).thenReturn(Optional.empty());

        scheduler().generateProFormaInvoices();
        verify(invoiceRepository, never()).save(any());
    }
}