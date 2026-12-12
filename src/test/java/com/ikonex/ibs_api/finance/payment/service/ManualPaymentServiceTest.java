package com.ikonex.ibs_api.finance.payment.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.RadiusUserService;
import com.ikonex.ibs_api.customer.service.SubscriptionService;
import com.ikonex.ibs_api.finance.invoice.entity.Invoice;
import com.ikonex.ibs_api.finance.invoice.repository.InvoiceRepository;
import com.ikonex.ibs_api.finance.payment.dto.ManualPaymentRequest;
import com.ikonex.ibs_api.finance.payment.dto.ManualPaymentResponse;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ManualPaymentServiceTest {

    private final CustomerUserRepository customerUserRepository = mock(CustomerUserRepository.class);
    private final PppoeAccountRepository pppoeAccountRepository = mock(PppoeAccountRepository.class);
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository = mock(PppoeSubscriptionRepository.class);
    private final PppoePackageRepository pppoePackageRepository = mock(PppoePackageRepository.class);
    private final PppoePaymentRepository pppoePaymentRepository = mock(PppoePaymentRepository.class);
    private final InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
    private final com.ikonex.ibs_api.finance.coa.service.AccountingService accountingService =
            mock(com.ikonex.ibs_api.finance.coa.service.AccountingService.class);
    private final SubscriptionService subscriptionService = mock(SubscriptionService.class);
    private final RadiusUserService radiusUserService = mock(RadiusUserService.class);

    private ManualPaymentService service() {
        return new ManualPaymentService(customerUserRepository, pppoeAccountRepository,
                pppoeSubscriptionRepository, pppoePackageRepository, pppoePaymentRepository,
                invoiceRepository, accountingService, subscriptionService, radiusUserService);
    }

    private void authAs(String username, String companyId) {
        UserPrincipal principal = UserPrincipal.builder().username(username).companyId(companyId).build();
        org.springframework.security.authentication.UsernamePasswordAuthenticationToken auth =
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal, null);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private CustomerUser customer(Long idxno, String companyId) {
        return CustomerUser.builder()
                .idxno(idxno)
                .username("cust" + idxno)
                .userid(UUID.randomUUID().toString())
                .companyId(companyId)
                .phoneNumber("0712345678")
                .build();
    }

    private PppoeAccount account(UUID customerId, String companyId) {
        PppoeAccount a = new PppoeAccount();
        a.setId(UUID.randomUUID());
        a.setCustomerId(customerId);
        a.setCustomerIdxno(42L);
        a.setUsername("pppoe_user");
        a.setCompanyId(companyId);
        a.setStationId(5L);
        a.setNetworkDeviceId(9L);
        return a;
    }

    private PppoeSubscription subscription(UUID customerId, PppoeAccount account) {
        PppoeSubscription s = new PppoeSubscription();
        s.setId(UUID.randomUUID());
        s.setCustomerId(customerId);
        s.setCustomerIdxno(42L);
        s.setAccount(account);
        s.setPackageId(UUID.randomUUID());
        s.setStatus(PppoeSubscriptionStatus.ACTIVE);
        s.setStartDate(java.time.LocalDate.now().minusDays(10));
        s.setExpiryDate(java.time.LocalDate.now().plusDays(20));
        s.setCreatedAt(LocalDateTime.now());
        return s;
    }

    private PppoePackage pkg(UUID id) {
        PppoePackage p = new PppoePackage();
        p.setId(id);
        p.setName("Home 10");
        p.setMikrotikRateLimit("10M/10M");
        p.setDurationDays(30);
        p.setIdleTimeoutSeconds(600);
        p.setDataCapMb(100L);
        p.setAcctInterimIntervalSeconds(300);
        return p;
    }

    private ManualPaymentRequest request(String channel, String amount) {
        ManualPaymentRequest r = new ManualPaymentRequest();
        r.setCustomerIdxno(42L);
        r.setAmount(new BigDecimal(amount));
        r.setChannel(channel);
        return r;
    }

    private PppoePayment savedPayment(PppoePayment p) {
        if (p.getId() == null) p.setId(UUID.randomUUID());
        return p;
    }

    @Test
    void happyPathPersistsCompletedPaymentRenewsAndPostsGl() {
        authAs("ops1", "CMP-A");
        CustomerUser cust = customer(42L, "CMP-A");
        UUID customerUuid = UUID.fromString(cust.getUserid());
        PppoeAccount account = account(customerUuid, "CMP-A");
        PppoeSubscription sub = subscription(customerUuid, account);
        PppoePackage pkg = pkg(sub.getPackageId());

        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(cust));
        when(pppoeAccountRepository.findByCustomerIdxno(42L)).thenReturn(List.of(account));
        when(pppoeSubscriptionRepository.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(pppoeSubscriptionRepository.findByCustomerIdAndStatus(customerUuid, PppoeSubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        when(pppoePackageRepository.findById(sub.getPackageId())).thenReturn(Optional.of(pkg));
        when(pppoePaymentRepository.save(any(PppoePayment.class))).thenAnswer(inv -> savedPayment(inv.getArgument(0)));

        ManualPaymentResponse response = service().recordManualPayment(request("CASH", "1500.00"), "ops1");

        assertNotNull(response.getPaymentId());
        assertTrue(response.getReferenceNumber().startsWith("MAN-"));
        assertEquals(new BigDecimal("1500.00"), response.getAmount());
        assertEquals("CASH", response.getChannel());

        ArgumentCaptor<PppoePayment> paymentCaptor = ArgumentCaptor.forClass(PppoePayment.class);
        verify(pppoePaymentRepository).save(paymentCaptor.capture());
        assertEquals(PppoePaymentStatus.COMPLETED, paymentCaptor.getValue().getStatus());
        assertEquals(customerUuid, paymentCaptor.getValue().getCustomerId());
    }



    @Test
    void happyPathPostsGlRenewsAndProvisionsRadius() {
        authAs("ops1", "CMP-A");
        CustomerUser cust = customer(42L, "CMP-A");
        UUID customerUuid = UUID.fromString(cust.getUserid());
        PppoeAccount account = account(customerUuid, "CMP-A");
        PppoeSubscription sub = subscription(customerUuid, account);
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(cust));
        accountRelationStubs(account, sub);
        when(pppoePaymentRepository.save(any(PppoePayment.class)))
                .thenAnswer(inv -> savedPayment(inv.getArgument(0)));

        ManualPaymentResponse response = service().recordManualPayment(request("BANK_TRANSFER", "2000.00"), "ops1");

        verify(accountingService).postManualPayment(
                eq(response.getPaymentId()),
                eq("MANUAL_BANK_TRANSFER"),
                eq(new BigDecimal("2000.00")),
                any(com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions.class),
                eq("1120"),
                eq("4200"));
        verify(subscriptionService).renewOrReactivateSubscriptionForPayment(
                customerUuid, account.getId(), sub.getId());
        verify(radiusUserService).updateUserPlan(eq("pppoe_user"), eq("10M/10M"), any(LocalDateTime.class),
                isNull(), eq(600), eq(100), isNull(), eq(300));
    }

    @Test
    void crossCompanyRejected() {
        authAs("ops1", "CMP-A");
        CustomerUser cust = customer(42L, "CMP-B");
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(cust));
        PppoeAccount account = account(UUID.randomUUID(), "CMP-B");
        when(pppoeAccountRepository.findByCustomerIdxno(42L)).thenReturn(List.of(account));
        ApiException ex = assertThrows(ApiException.class,
                () -> service().recordManualPayment(request("CASH", "100.00"), "ops1"));
        assertEquals(403, ex.getStatus().value());
    }

    @Test
    void nonPppoeCustomerRejected() {
        authAs("ops1", "CMP-A");
        CustomerUser cust = customer(42L, "CMP-A");
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(cust));
        when(pppoeAccountRepository.findByCustomerIdxno(42L)).thenReturn(List.of());
        ApiException ex = assertThrows(ApiException.class,
                () -> service().recordManualPayment(request("CASH", "100.00"), "ops1"));
        assertEquals(400, ex.getStatus().value());
        verify(pppoePaymentRepository, never()).save(any());
    }

    @Test
    void invalidAmountRejected() {
        authAs("ops1", "CMP-A");
        CustomerUser cust = customer(42L, "CMP-A");
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(cust));
        when(pppoeAccountRepository.findByCustomerIdxno(42L))
                .thenReturn(List.of(account(UUID.randomUUID(), "CMP-A")));
        assertThrows(ApiException.class,
                () -> service().recordManualPayment(request("CASH", "0.00"), "ops1"));
        assertThrows(ApiException.class,
                () -> service().recordManualPayment(request("CASH", "10.001"), "ops1"));
        assertThrows(ApiException.class,
                () -> service().recordManualPayment(request("UNKNOWN", "10.00"), "ops1"));
        verify(pppoePaymentRepository, never()).save(any());
    }

    @Test
    void paidInvoiceRejected() {
        authAs("ops1", "CMP-A");
        CustomerUser cust = customer(42L, "CMP-A");
        UUID customerUuid = UUID.fromString(cust.getUserid());
        PppoeAccount account = account(customerUuid, "CMP-A");
        PppoeSubscription sub = subscription(customerUuid, account);
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(cust));
        accountRelationStubs(account, sub);
        when(pppoePaymentRepository.save(any(PppoePayment.class)))
                .thenAnswer(inv -> savedPayment(inv.getArgument(0)));

        Invoice paid = Invoice.builder()
                .id(11L)
                .invoiceNumber("INV-1")
                .companyId("CMP-A")
                .status("PAID")
                .build();
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(cust));
        when(invoiceRepository.findById(11L)).thenReturn(Optional.of(paid));

        ManualPaymentRequest req = request("CASH", "500.00");
        req.setInvoiceId(11L);
        ApiException ex = assertThrows(ApiException.class,
                () -> service().recordManualPayment(req, "ops1"));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void unpaidInvoiceMarkedPaid() {
        authAs("ops1", "CMP-A");
        CustomerUser cust = customer(42L, "CMP-A");
        UUID customerUuid = UUID.fromString(cust.getUserid());
        PppoeAccount account = account(customerUuid, "CMP-A");
        PppoeSubscription sub = subscription(customerUuid, account);
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(cust));
        accountRelationStubs(account, sub);
        when(pppoePaymentRepository.save(any(PppoePayment.class)))
                .thenAnswer(inv -> savedPayment(inv.getArgument(0)));

        Invoice unpaid = Invoice.builder()
                .id(12L)
                .invoiceNumber("INV-2")
                .companyId("CMP-A")
                .status("UNPAID")
                .build();
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(cust));
        when(invoiceRepository.findById(12L)).thenReturn(Optional.of(unpaid));

        ManualPaymentRequest req = request("CASH", "500.00");
        req.setInvoiceId(12L);
        ManualPaymentResponse response = service().recordManualPayment(req, "ops1");

        ArgumentCaptor<Invoice> invoiceCaptor = ArgumentCaptor.forClass(Invoice.class);
        verify(invoiceRepository).save(invoiceCaptor.capture());
        assertEquals("PAID", invoiceCaptor.getValue().getStatus());
        assertEquals(response.getReferenceNumber(), invoiceCaptor.getValue().getPaymentReference());
    }

    private void accountRelationStubs(PppoeAccount account, PppoeSubscription sub) {
        when(pppoeAccountRepository.findByCustomerIdxno(42L)).thenReturn(List.of(account));
        when(pppoeSubscriptionRepository.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(pppoeSubscriptionRepository.findByCustomerIdAndStatus(account.getCustomerId(), PppoeSubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        when(pppoePackageRepository.findById(sub.getPackageId()))
                .thenReturn(Optional.of(pkg(sub.getPackageId())));
    }

    @AfterEach
    void tearDown() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        com.ikonex.ibs_api.security.context.TenantContext.clear();
    }
}