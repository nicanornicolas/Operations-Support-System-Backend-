package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushQueryResponseDto;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The portal's wait for a payment: Safaricom is asked instead of waiting for a late callback. */
class StkStatusCheckTest {

    private final TriggerPaymentRepository payments = mock(TriggerPaymentRepository.class);
    private final MpesaService mpesa = mock(MpesaService.class);
    private final UnifiedPaymentCallbackService callbacks = mock(UnifiedPaymentCallbackService.class);
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final StkStatusCheck check = new StkStatusCheck(payments, mpesa, callbacks, 8, 6, now::get);

    private TriggerPayment waiting(int secondsAgo) {
        TriggerPayment payment = TriggerPayment.builder()
                .id(UUID.randomUUID()).status("PENDING_USER_PIN").checkoutRequestId("ws_CO_123")
                .companyId("CMP-BST-002").sessionId(32601L)
                .datecreated(BusinessTime.nowEat().minusSeconds(secondsAgo)).build();
        when(payments.findFirstBySessionIdOrderByUpdatedAtDesc(32601L)).thenReturn(Optional.of(payment));
        return payment;
    }

    private static StkPushQueryResponseDto answer(Integer resultCode) {
        StkPushQueryResponseDto result = new StkPushQueryResponseDto();
        result.setResultCode(resultCode);
        result.setResultDesc(resultCode != null && resultCode == 0 ? "The service request is processed successfully." : "Request cancelled by user");
        return result;
    }

    @Test
    void aPaidPromptIsSettledWithoutWaitingForTheCallback() {
        waiting(10);
        when(mpesa.queryStkPush("ws_CO_123", "CMP-BST-002")).thenReturn(answer(0));

        check.checkWhileWaiting(32601L);

        ArgumentCaptor<MpesaCallbackDto> settled = ArgumentCaptor.forClass(MpesaCallbackDto.class);
        verify(callbacks).processCallback(settled.capture());
        assertThat(settled.getValue().getBody().getStkCallback().getCheckoutRequestID()).isEqualTo("ws_CO_123");
        assertThat(settled.getValue().getBody().getStkCallback().getResultCode()).isZero();
    }

    @Test
    void safaricomIsNotAskedInTheFirstSecondsNorMoreThanEverySixSeconds() {
        waiting(3);
        check.checkWhileWaiting(32601L);
        verify(mpesa, never()).queryStkPush(anyString(), anyString());

        waiting(10);
        when(mpesa.queryStkPush("ws_CO_123", "CMP-BST-002")).thenReturn(answer(null)); // still on the phone
        check.checkWhileWaiting(32601L);
        now.addAndGet(2_000);
        check.checkWhileWaiting(32601L);
        verify(mpesa, times(1)).queryStkPush(anyString(), anyString());

        now.addAndGet(5_000);
        check.checkWhileWaiting(32601L);
        verify(mpesa, times(2)).queryStkPush(anyString(), anyString());
        verify(callbacks, never()).processCallback(any());
    }

    @Test
    void aCancelledPromptIsMarkedFailedSoThePortalStopsWaiting() {
        TriggerPayment payment = waiting(12);
        when(mpesa.queryStkPush("ws_CO_123", "CMP-BST-002")).thenReturn(answer(1032));

        check.checkWhileWaiting(32601L);

        verify(payments).markFailedIfNotSettled(eq(payment.getId()), eq("FAILED: Request cancelled by user"), any());
    }
}
