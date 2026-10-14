package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.paymentintegration.event.PaymentConfirmedEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentConfirmationSmsListenerTest {

    private final SmsService sms = mock(SmsService.class);

    @Test
    void onePerReceiptUnderThePaymentsCompany() {
        new PaymentConfirmationSmsListener(sms, true).onConfirmed(
                new PaymentConfirmedEvent("254712345678", "CMP-BEDAK", new BigDecimal("50.00"), "QAB12CD34", "HOTSPOT", null));

        ArgumentCaptor<SmsService.SmsRequest> sent = ArgumentCaptor.forClass(SmsService.SmsRequest.class);
        verify(sms).enqueue(sent.capture());
        assertEquals("254712345678", sent.getValue().phone());
        assertEquals("CMP-BEDAK", sent.getValue().companyCode());
        assertEquals("PAYMENT_CONFIRMED:QAB12CD34", sent.getValue().dedupeKey());
        assertEquals("Payment of KES 50 received, ref QAB12CD34. Your device is being connected. Thank you.",
                sent.getValue().content());
        assertTrue(sent.getValue().content().length() <= 160);
    }

    @Test
    void pppoeAndManualSayTheSubscriptionIsRenewed() {
        String text = PaymentConfirmationSmsListener.message(
                new PaymentConfirmedEvent("254712345678", "CMP-BEDAK", new BigDecimal("1500"), "MP-20261014-0001", "MANUAL", 7L));
        assertEquals("Payment of KES 1500 received, ref MP-20261014-0001. Your internet subscription is renewed. Thank you.", text);
    }

    @Test
    void switchedOffSendsNothing() {
        new PaymentConfirmationSmsListener(sms, false).onConfirmed(
                new PaymentConfirmedEvent("254712345678", "CMP-BEDAK", BigDecimal.TEN, "QAB12CD34", "PPPOE", 7L));
        verify(sms, never()).enqueue(any());
    }

    @Test
    void aQueueFailureNeverReachesThePayment() {
        when(sms.enqueue(any())).thenThrow(new IllegalStateException("database down"));
        new PaymentConfirmationSmsListener(sms, true).onConfirmed(
                new PaymentConfirmedEvent("254712345678", "CMP-BEDAK", BigDecimal.TEN, "QAB12CD34", "PPPOE", 7L));
    }
}
