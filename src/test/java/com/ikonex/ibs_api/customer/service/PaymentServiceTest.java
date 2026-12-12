package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoePaymentRequest;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** PPPoE M-Pesa payments: what may be requested, and that one payment settles and renews once. */
class PaymentServiceTest {

    private static final String CHECKOUT_ID = "ws_CO_1";

    private final UUID customerId = UUID.randomUUID();
    private final UUID packageId = UUID.randomUUID();

    private PppoePaymentRepository paymentRepository;
    private MpesaService mpesaService;
    private SubscriptionService subscriptionService;
    private PppoeSubscriptionRepository subscriptionRepository;
    private PppoePackageRepository packageRepository;
    private AccountingService accountingService;
    private PaymentService service;
    private PppoeAccount account;
    private PppoeSubscription subscription;

    @BeforeEach
    void setUp() {
        paymentRepository = mock(PppoePaymentRepository.class);
        mpesaService = mock(MpesaService.class);
        subscriptionService = mock(SubscriptionService.class);
        subscriptionRepository = mock(PppoeSubscriptionRepository.class);
        packageRepository = mock(PppoePackageRepository.class);
        accountingService = mock(AccountingService.class);
        CustomerUserRepository customerUserRepository = mock(CustomerUserRepository.class);
        PppoeAccountRepository accountRepository = mock(PppoeAccountRepository.class);
        service = new PaymentService(paymentRepository, mpesaService, subscriptionService, customerUserRepository,
                accountRepository, subscriptionRepository, accountingService, packageRepository,
                mock(CustomerRepository.class), mock(CompanyAccess.class));

        CustomerUser customer = new CustomerUser();
        customer.setIdxno(7L);
        customer.setCompanyId("CMP-ADR-001");
        when(customerUserRepository.findByUserid(customerId.toString())).thenReturn(Optional.of(customer));

        account = PppoeAccount.builder().id(UUID.randomUUID()).customerId(customerId).username("jane")
                .companyId("CMP-ADR-001").build();
        when(accountRepository.findByCustomerId(customerId)).thenReturn(List.of(account));

        subscription = PppoeSubscription.builder().id(UUID.randomUUID()).customerId(customerId).account(account)
                .packageId(packageId).expiryDate(LocalDate.now().minusDays(3)).status(PppoeSubscriptionStatus.EXPIRED)
                .createdAt(LocalDateTime.now().minusDays(33)).build();
        when(subscriptionRepository.findByAccount_Id(account.getId())).thenReturn(List.of(subscription));
        when(packageRepository.findById(packageId)).thenReturn(Optional.of(
                PppoePackage.builder().id(packageId).name("Home 10").price(new BigDecimal("1500.00")).build()));

        when(paymentRepository.save(any(PppoePayment.class))).thenAnswer(call -> call.getArgument(0));
        when(paymentRepository.saveAndFlush(any(PppoePayment.class))).thenAnswer(call -> call.getArgument(0));
    }

    private PppoePaymentRequest request(String amount) {
        PppoePaymentRequest request = new PppoePaymentRequest();
        request.setCustomerId(customerId);
        request.setPhoneNumber("254712345678");
        request.setAmount(new BigDecimal(amount));
        return request;
    }

    private MpesaCallbackDto successCallback() {
        MpesaCallbackDto.CallbackItem receipt = new MpesaCallbackDto.CallbackItem();
        receipt.setName("MpesaReceiptNumber");
        receipt.setValue("SJK1ABCDEF");
        MpesaCallbackDto.CallbackMetadata metadata = new MpesaCallbackDto.CallbackMetadata();
        metadata.setItem(List.of(receipt));
        MpesaCallbackDto.StkCallback stk = new MpesaCallbackDto.StkCallback();
        stk.setCheckoutRequestID(CHECKOUT_ID);
        stk.setResultCode(0);
        stk.setCallbackMetadata(metadata);
        MpesaCallbackDto.Body body = new MpesaCallbackDto.Body();
        body.setStkCallback(stk);
        MpesaCallbackDto callback = new MpesaCallbackDto();
        callback.setBody(body);
        return callback;
    }

    private PppoePayment pendingPayment() {
        PppoePayment payment = PppoePayment.builder().id(UUID.randomUUID()).customerId(customerId).customerIdxno(7L)
                .account(account).subscription(subscription).amount(new BigDecimal("1500.00"))
                .status(PppoePaymentStatus.PENDING).checkoutRequestId(CHECKOUT_ID).build();
        when(paymentRepository.findByCheckoutRequestId(CHECKOUT_ID)).thenReturn(Optional.of(payment));
        return payment;
    }

    @Test
    void aPaymentCannotBeRequestedForACustomerWithNoPackage() {
        when(subscriptionRepository.findByAccount_Id(account.getId())).thenReturn(List.of());

        ApiException ex = assertThrows(ApiException.class, () -> service.initiateStkPush(request("1500")));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        verifyNoInteractions(mpesaService);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void anAmountBelowThePackagePriceIsRefused() {
        ApiException ex = assertThrows(ApiException.class, () -> service.initiateStkPush(request("1")));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        verifyNoInteractions(mpesaService);
    }

    @Test
    void aPromptThatCouldNotBeSentIsReportedAndThePaymentKeptAsFailed() {
        when(mpesaService.initiateStkPush(anyString(), anyString(), anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("credentials could not be read"));

        ApiException ex = assertThrows(ApiException.class, () -> service.initiateStkPush(request("1500")));

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());
        org.mockito.ArgumentCaptor<PppoePayment> saved = org.mockito.ArgumentCaptor.forClass(PppoePayment.class);
        verify(paymentRepository, times(2)).save(saved.capture());
        assertEquals(PppoePaymentStatus.FAILED, saved.getValue().getStatus());
        assertEquals(subscription, saved.getValue().getSubscription());
    }

    @Test
    void aSettledPaymentRenewsTheSubscriptionOnce() {
        PppoePayment payment = pendingPayment();
        when(paymentRepository.lockStatusByCheckoutRequestId(CHECKOUT_ID)).thenReturn(Optional.of("PENDING"));

        service.handleCallback(successCallback());

        assertEquals(PppoePaymentStatus.COMPLETED, payment.getStatus());
        verify(subscriptionService).renewOrReactivateSubscriptionForPayment(customerId, account.getId(), subscription.getId());
        verify(subscriptionService, never()).renewOrReactivateSubscription(any());
    }

    @Test
    void aRepeatedCallbackForASettledPaymentChangesNothing() {
        pendingPayment();
        when(paymentRepository.lockStatusByCheckoutRequestId(CHECKOUT_ID)).thenReturn(Optional.of("COMPLETED"));

        service.handleCallback(successCallback());

        verifyNoInteractions(subscriptionService, accountingService);
        verify(paymentRepository, never()).saveAndFlush(any());
    }
}
