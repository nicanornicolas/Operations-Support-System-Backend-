package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The purchase SMS (code and how to reconnect) goes out from the path every settled M-Pesa
 * purchase takes. It was first wired into activateSession, which nothing calls.
 */
class HotspotPurchaseSmsTest {

    private final HotspotSessionRepository sessions = mock(HotspotSessionRepository.class);
    private final TriggerPaymentRepository payments = mock(TriggerPaymentRepository.class);
    private final SmsService sms = mock(SmsService.class);

    private HotspotSessionService service() throws Exception {
        Constructor<?> constructor = Arrays.stream(HotspotSessionService.class.getConstructors())
                .max((a, b) -> Integer.compare(a.getParameterCount(), b.getParameterCount()))
                .orElseThrow();
        Object[] args = Arrays.stream(constructor.getParameterTypes())
                .map(type -> type == HotspotSessionRepository.class ? sessions
                        : type == TriggerPaymentRepository.class ? payments
                        : mock(type))
                .toArray();
        HotspotSessionService service = (HotspotSessionService) constructor.newInstance(args);
        ReflectionTestUtils.setField(service, "smsService", sms);
        return service;
    }

    @Test
    void aSettledPurchaseSendsItsSms() throws Exception {
        UUID paymentId = UUID.randomUUID();
        HotspotSession session = new HotspotSession();
        session.setId(32601L);
        session.setVoucherCode("F5C8B8B5");
        session.setPayerPhone("254180148801");
        session.setClientPhone("254180148801");
        session.setCompanyId("CMP-BST-002");
        session.setSessionStatus("PENDING");
        session.setSessionTimeout(3600L);
        TriggerPayment payment = TriggerPayment.builder()
                .id(paymentId).sessionId(32601L).status("PAID_GL_POSTED").mpesaReceipt("UK3PC0ENZQ")
                .amount(new BigDecimal("20")).build();
        when(payments.findById(paymentId)).thenReturn(Optional.of(payment));
        when(sessions.findById(32601L)).thenReturn(Optional.of(session));

        service().provisionSettledPayment(paymentId);

        ArgumentCaptor<SmsService.SmsRequest> sent = ArgumentCaptor.forClass(SmsService.SmsRequest.class);
        verify(sms).enqueue(sent.capture());
        // the package waits for its first sign-in: its time starts then
        assertThat(sent.getValue().content()).startsWith("Wi-Fi code F5C8B8B5, starts when you connect (by ")
                .endsWith("M-Pesa code UK3PC0ENZQ.");
        assertThat(sent.getValue().content().length()).isLessThanOrEqualTo(160); // one SMS part
        assertThat(sent.getValue().dedupeKey()).isEqualTo("hotspot-code:" + paymentId);
    }
}
