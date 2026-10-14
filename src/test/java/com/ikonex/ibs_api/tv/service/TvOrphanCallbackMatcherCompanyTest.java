package com.ikonex.ibs_api.tv.service;

import com.ikonex.ibs_api.paymentintegration.entity.OrphanedMpesaCallback;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.OrphanedMpesaCallbackRepository;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.paymentintegration.service.PaymentCallbackGateway;
import com.ikonex.ibs_api.paymentintegration.service.UnifiedPaymentCallbackService;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The sweep reads in platform scope; a payment is only changed under its own company. */
class TvOrphanCallbackMatcherCompanyTest {

    private final UUID bedak = UUID.randomUUID();
    private TriggerPaymentRepository payments;
    private OrphanedMpesaCallbackRepository orphans;
    private CompanyWork companyWork;
    private TenantRegistry registry;
    private TvOrphanCallbackMatcher matcher;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        payments = mock(TriggerPaymentRepository.class);
        orphans = mock(OrphanedMpesaCallbackRepository.class);
        companyWork = mock(CompanyWork.class);
        registry = mock(TenantRegistry.class);
        when(companyWork.callUnder(any(), anyString(), any())).thenAnswer(i -> ((Supplier<Object>) i.getArgument(2)).get());
        when(registry.getId("CMP-BEDAK")).thenReturn(bedak);
        matcher = new TvOrphanCallbackMatcher(payments, orphans, mock(UnifiedPaymentCallbackService.class),
                mock(PaymentCallbackGateway.class), mock(MpesaService.class), companyWork, registry);
    }

    @Test
    void anAmbiguousMatchIsFlaggedUnderThePaymentsCompany() {
        TriggerPayment payment = openPayment("CMP-BEDAK");
        when(orphans.findUnmatchedSuccess(any(), any(), any(), any())).thenReturn(List.of(callback("ws_1"), callback("ws_2")));

        matcher.matchOnce();

        verify(companyWork).callUnder(eq(bedak), eq("tv-orphan:park"), any());
        verify(payments).flagForReview(payment.getId(), TvOrphanCallbackMatcher.AMBIGUOUS);
    }

    @Test
    void aPaymentOfNoKnownCompanyIsNotWritten() {
        TriggerPayment payment = openPayment("CMP-UNKNOWN");
        when(orphans.findUnmatchedSuccess(any(), any(), any(), any())).thenReturn(List.of(callback("ws_1"), callback("ws_2")));

        matcher.matchOnce();

        verify(payments, never()).flagForReview(payment.getId(), TvOrphanCallbackMatcher.AMBIGUOUS);
    }

    private TriggerPayment openPayment(String company) {
        TriggerPayment payment = TriggerPayment.builder().id(UUID.randomUUID()).companyId(company)
                .customerNumber("254712345678").amount(new BigDecimal("50.00"))
                .datecreated(LocalDateTime.now().minusMinutes(30)).issuccessfull(false).build();
        when(payments.findByStatusAndCheckoutRequestIdIsNullAndDatecreatedAfter(any(), any())).thenReturn(List.of(payment));
        return payment;
    }

    private static OrphanedMpesaCallback callback(String checkout) {
        return OrphanedMpesaCallback.builder().checkoutRequestId(checkout).resultCode(0).payerPhone("254712345678")
                .amount(new BigDecimal("50.00")).receivedAt(LocalDateTime.now().minusMinutes(29)).build();
    }
}
