package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentGatewayEvent;
import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentIntent;
import com.ikonex.ibs_api.domain.reconciliation.repository.PaymentGatewayEventRepository;
import com.ikonex.ibs_api.domain.reconciliation.repository.PaymentIntentRepository;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaReconciliationEntryRepository;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaTransactionStatusAuditRepository;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B5 — regression test for the auto-heal double-post guard.
 *
 * The two settlement paths use DIFFERENT idempotency keys:
 *   webhook  : sourceType MPESA_HOTSPOT / MPESA_TV, sourceId = TriggerPayment.id
 *   auto-heal: sourceType MPESA_RECEIPT,       sourceId = PaymentGatewayEvent.id
 * and AccountingService dedupes on (sourceType, sourceId, accountCode). On that basis
 * alone the guard looks absent, and a receipt settled by the webhook that is later seen
 * by the Pull sweep would be posted twice.
 *
 * The traced guard is DarajaReconciliationService.healUnmatched: `eventReceipts` is
 * populated from paymentGatewayEventRepository.findByReceiptNumberIn(...), which includes
 * webhook-settled receipts, so the auto-heal returns early. This test pins that. If it
 * ever fails, the fix is to harden AccountingService with the four-way source-type probe
 * already used in DarajaReconciliationService.postToLedger.
 */
class DarajaReconciliationServiceAutoHealTest {

    private static final String RECEIPT = "UJ1389HJYO";
    private static final String CHECKOUT = "ws_CO_10102026120000000000";
    private static final LocalDate DAY = LocalDate.of(2026, 10, 1);

    private DarajaReconciliationService service;
    private DarajaAutoHealService autoHealService;
    private PaymentGatewayEventRepository gatewayEventRepository;
    private TriggerPaymentRepository triggerPaymentRepository;
    private PppoePaymentRepository pppoePaymentRepository;
    private PaymentIntentRepository paymentIntentRepository;
    private MpesaReconciliationEntryRepository reconciliationRepository;
    private PaymentAccountRepository paymentAccountRepository;

    @BeforeEach
    void setUp() {
        autoHealService = mock(DarajaAutoHealService.class);
        gatewayEventRepository = mock(PaymentGatewayEventRepository.class);
        triggerPaymentRepository = mock(TriggerPaymentRepository.class);
        pppoePaymentRepository = mock(PppoePaymentRepository.class);
        paymentIntentRepository = mock(PaymentIntentRepository.class);
        reconciliationRepository = mock(MpesaReconciliationEntryRepository.class);
        paymentAccountRepository = mock(PaymentAccountRepository.class);

        when(paymentIntentRepository.findByCheckoutRequestIdIn(any())).thenReturn(List.of());
        when(gatewayEventRepository.findByReceiptNumberIn(any())).thenReturn(List.of());
        when(pppoePaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());
        when(triggerPaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());
        when(triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(any(), any()))
                .thenReturn(List.of());
        when(reconciliationRepository.findByReconciliationDateAndReceiptNo(any(), anyString()))
                .thenReturn(Optional.empty());

        service = new DarajaReconciliationService(
                mock(MpesaService.class),
                new MpesaConfig(),
                mock(WebClient.Builder.class),
                new ObjectMapper(),
                pppoePaymentRepository,
                triggerPaymentRepository,
                mock(CompanyRepository.class),
                paymentAccountRepository,
                mock(MpesaTransactionStatusAuditRepository.class),
                reconciliationRepository,
                paymentIntentRepository,
                gatewayEventRepository,
                autoHealService,
                mock(CustomerRepository.class),
                mock(CustomerUserRepository.class),
                mock(NetPackageRepository.class),
                mock(AccountingService.class),
                mock(AccountPostingRepository.class));
    }

    private void givenDarajaTransaction(String receipt, String checkout) {
        when(paymentIntentRepository.findByCheckoutRequestIdIn(any()))
                .thenReturn(List.of(intent(checkout)));
        when(gatewayEventRepository.findByReceiptNumberIn(any()))
                .thenReturn(List.of(gatewayEvent(receipt)));
        // Spy the sweep so the Pull call is a fixture, not a live Safaricom request.
        // The @CircuitBreaker/@Retry annotations only apply on the Spring proxy, so a
        // plain Mockito spy runs the real reconcileWindow body unchanged.
        DarajaReconciliationService spy = org.mockito.Mockito.spy(service);
        doReturn(List.of(new DarajaReconciliationService.DarajaTransaction(
                "CMP-ADR-001", receipt, checkout, BigDecimal.valueOf(100), null,
                "254712345678", "254712345678", "{}")))
                .when(spy).pullTransactionsForWindow(any(), any());
        service = spy;
    }

    private PaymentIntent intent(String checkout) {
        PaymentIntent intent = new PaymentIntent();
        intent.setId(UUID.randomUUID());
        intent.setCheckoutRequestId(checkout);
        intent.setPhoneNumber("254712345678");
        return intent;
    }

    private PaymentGatewayEvent gatewayEvent(String receipt) {
        PaymentGatewayEvent event = new PaymentGatewayEvent();
        event.setId(UUID.randomUUID());
        event.setReceiptNumber(receipt);
        return event;
    }

    @Test
    void aReceiptAlreadySettledByTheWebhookIsNeverAutoHealedTwice() {
        givenDarajaTransaction(RECEIPT, CHECKOUT);

        // The receipt is settled by the webhook, so the gateway-event table already has
        // it. findByReceiptNumberIn is the guard's only input for that fact.
        when(gatewayEventRepository.findByReceiptNumberIn(any()))
                .thenReturn(List.of(gatewayEvent(RECEIPT)));

        service.reconcileWindow(DAY);

        verify(autoHealService, never()).heal(anyString(), anyString(), any(), anyString(), any(), anyString());
    }

    @Test
    void theGuardProbesTheGatewayEventsTableByReceiptNotByCheckoutRequest() {
        givenDarajaTransaction(RECEIPT, CHECKOUT);
        when(gatewayEventRepository.findByReceiptNumberIn(any()))
                .thenReturn(List.of(gatewayEvent(RECEIPT)));

        service.reconcileWindow(DAY);

        // If the guard ever keys on the checkout request or the payment id instead of the
        // receipt, it stops covering webhook-settled receipts and this test's verify above
        // starts failing. Pin the key set so the change is deliberate.
        verify(gatewayEventRepository).findByReceiptNumberIn(Set.of(RECEIPT));
    }

    @Test
    void anAlreadySettledReceiptIsStillRecordedAsAutoHealedNotUnmatched() {
        givenDarajaTransaction(RECEIPT, CHECKOUT);
        when(gatewayEventRepository.findByReceiptNumberIn(any()))
                .thenReturn(List.of(gatewayEvent(RECEIPT)));

        service.reconcileWindow(DAY);

        var captor = org.mockito.ArgumentCaptor.forClass(
                com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry.class);
        verify(reconciliationRepository).save(captor.capture());
        assertEqualsAutoHealed(captor.getValue());
    }

    private void assertEqualsAutoHealed(
            com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry entry) {
        org.junit.jupiter.api.Assertions.assertEquals("AUTO_HEALED", entry.getOutcome(),
                "a settled receipt must keep its stable outcome instead of flipping back to UNMATCHED_IN_IBS");
        org.junit.jupiter.api.Assertions.assertTrue(entry.getResolved());
    }

    @Test
    void aReceiptWithNoGatewayEventAndNoIntentStaysUnmatchedForManualReview() {
        when(paymentIntentRepository.findByCheckoutRequestIdIn(any())).thenReturn(List.of());
        when(gatewayEventRepository.findByReceiptNumberIn(any())).thenReturn(List.of());
        when(pppoePaymentRepository.findByStatusAndCreatedAtBetween(any(), any(), any())).thenReturn(List.of());

        service.reconcileWindow(DAY);

        verify(autoHealService, never()).heal(anyString(), anyString(), any(), anyString(), any(), anyString());
    }

    @Test
    void triggerPaymentsSettledInTheWindowButAbsentFromDarajaAreFlagged() {
        when(paymentIntentRepository.findByCheckoutRequestIdIn(any())).thenReturn(List.of());
        when(gatewayEventRepository.findByReceiptNumberIn(any())).thenReturn(List.of());
        when(pppoePaymentRepository.findByStatusAndCreatedAtBetween(any(), any(), any())).thenReturn(List.of());

        TriggerPayment orphan = new TriggerPayment();
        orphan.setId(UUID.randomUUID());
        orphan.setMpesaReceipt("UJ00000000");
        orphan.setCompanyId("CMP-ADR-001");
        orphan.setCustomerNumber("254712345678");
        orphan.setAmount(BigDecimal.TEN);
        when(triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(any(), any()))
                .thenReturn(List.of(orphan));

        // The company must have a REGISTERED Pull shortcode. Otherwise the sweep now
        // suppresses UNMATCHED_IN_DARAJA entirely, because an unregistered shortcode makes
        // every payment look unmatched and reporting that is noise, not a finding.
        PaymentAccount registered = new PaymentAccount();
        registered.setId(UUID.randomUUID());
        registered.setShortCode("600000");
        registered.setPullRegistrationStatus(DarajaPullRegistrationService.STATUS_REGISTERED);
        registered.setIsActive(true);
        com.ikonex.ibs_api.domain.company.entity.Company adrinold =
                new com.ikonex.ibs_api.domain.company.entity.Company();
        adrinold.setCode("CMP-ADR-001");
        adrinold.setId(UUID.randomUUID());
        registered.setCompany(adrinold);
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of(registered));

        service.reconcileWindow(DAY);

        var captor = org.mockito.ArgumentCaptor.forClass(
                com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry.class);
        verify(reconciliationRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        assertTrue(captor.getAllValues().stream()
                        .anyMatch(e -> "UNMATCHED_IN_DARAJA".equals(e.getOutcome())),
                "a completed IBS payment missing from the Daraja sweep must be flagged for audit");
    }
}
