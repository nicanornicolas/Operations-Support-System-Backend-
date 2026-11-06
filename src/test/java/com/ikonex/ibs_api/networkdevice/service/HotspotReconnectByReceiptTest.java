package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Private Wi-Fi addresses (2026-11-06): a customer whose phone presents a new MAC gets the
 * purchase back with the paying phone number and the M-Pesa code, or the voucher code; the
 * purchase moves to the new device, one device per purchase.
 */
class HotspotReconnectByReceiptTest {

    private static final String OLD_MAC = "D6:A7:59:80:E4:72";
    private static final String NEW_MAC = "2A:11:3C:44:55:66";
    private static final String RECEIPT = "UK3PC0ENZQ";

    private final HotspotSessionRepository sessions = mock(HotspotSessionRepository.class);
    private final TriggerPaymentRepository payments = mock(TriggerPaymentRepository.class);
    private final HotspotRadiusService radius = mock(HotspotRadiusService.class);
    private final ReconnectAttemptLimiter limiter = mock(ReconnectAttemptLimiter.class);
    private final SmsService sms = mock(SmsService.class);

    private HotspotSessionService service() throws Exception {
        Constructor<?> constructor = Arrays.stream(HotspotSessionService.class.getConstructors())
                .max((a, b) -> Integer.compare(a.getParameterCount(), b.getParameterCount()))
                .orElseThrow();
        Object[] args = Arrays.stream(constructor.getParameterTypes())
                .map(type -> type == HotspotSessionRepository.class ? sessions
                        : type == TriggerPaymentRepository.class ? payments
                        : type == HotspotRadiusService.class ? radius
                        : mock(type))
                .toArray();
        HotspotSessionService service = (HotspotSessionService) constructor.newInstance(args);
        ReflectionTestUtils.setField(service, "reconnectAttemptLimiter", limiter);
        ReflectionTestUtils.setField(service, "smsService", sms);
        return service;
    }

    private static HotspotSession paidSession(LocalDateTime expiresAt) {
        NetworkDevice router = new NetworkDevice();
        router.setId(74L);
        router.setName("BEESMART B - KONAMBAYA");
        HotspotSession session = new HotspotSession();
        session.setId(32601L);
        session.setVoucherCode("F5C8B8B5");
        session.setMacAddress(OLD_MAC);
        session.setPayerPhone("254180148801");
        session.setClientPhone("254180148801");
        session.setCompanyId("CMP-BST-002");
        session.setSessionStatus("ACTIVE");
        session.setConcurrentUserLimit(1);
        session.setExpiresAt(expiresAt);
        session.setDevice(router);
        return session;
    }

    private void paid(HotspotSession session) {
        TriggerPayment payment = TriggerPayment.builder()
                .id(UUID.randomUUID()).mpesaReceipt(RECEIPT).customerNumber("254180148801")
                .issuccessfull(true).sessionId(session.getId()).build();
        when(payments.findByMpesaReceipt(RECEIPT)).thenReturn(Optional.of(payment));
        when(sessions.findById(session.getId())).thenReturn(Optional.of(session));
    }

    @Test
    void thePayingNumberAndMpesaCodeMoveThePurchaseToTheNewDevice() throws Exception {
        HotspotSession session = paidSession(BusinessTime.nowEat().plusHours(3));
        paid(session);

        service().reconnectByReceipt("0180 148 801", " uk3pc0enzq ", NEW_MAC, "10.50.50.23");

        assertThat(session.getMacAddress()).isEqualTo(NEW_MAC);
        assertThat(session.getIpAddress()).isEqualTo("10.50.50.23");
        verify(radius).deleteHotspotUser(isNull(), eq(OLD_MAC), isNull()); // the old device loses its login
        verify(radius).createHotspotUsersBatch(any());                     // the new one gets it
        verify(limiter, never()).failed(any());
    }

    @Test
    void aCodeThatIsNotThisNumbersPurchaseIsRefusedAndCounted() throws Exception {
        paid(paidSession(BusinessTime.nowEat().plusHours(3)));

        assertThatThrownBy(() -> service().reconnectByReceipt("0712345678", RECEIPT, NEW_MAC, "10.50.50.23"))
                .isInstanceOf(CodedApiException.class)
                .satisfies(e -> assertThat(((CodedApiException) e).getCode()).isEqualTo("PURCHASE_NOT_FOUND"));
        verify(limiter).failed("254712345678");
        verify(radius, never()).createHotspotUsersBatch(any());
    }

    @Test
    void aNumberWithTooManyWrongCodesIsPaused() throws Exception {
        org.mockito.Mockito.doThrow(new CodedApiException(ReconnectAttemptLimiter.TOO_MANY_ATTEMPTS, "wait",
                HttpStatus.TOO_MANY_REQUESTS)).when(limiter).requireAllowed("254180148801");

        assertThatThrownBy(() -> service().reconnectByReceipt("0180148801", RECEIPT, NEW_MAC, "10.50.50.23"))
                .isInstanceOf(CodedApiException.class);
        verify(payments, never()).findByMpesaReceipt(any());
    }

    @Test
    void anEndedPackageIsNotBroughtBack() throws Exception {
        paid(paidSession(BusinessTime.nowEat().minusMinutes(5)));

        assertThatThrownBy(() -> service().reconnectByReceipt("0180148801", RECEIPT, NEW_MAC, "10.50.50.23"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("has ended");
    }

    @Test
    void aVoucherCodeTypedOnANewDeviceMovesThePurchaseInsteadOfBeingRefused() throws Exception {
        HotspotSession session = paidSession(BusinessTime.nowEat().plusHours(3));
        when(sessions.findFirstByVoucherCodeOrderByCreatedAtDesc("F5C8B8B5")).thenReturn(Optional.of(session));

        service().activateVoucher("f5c8b8b5", NEW_MAC, "10.50.50.23");

        assertThat(session.getMacAddress()).isEqualTo(NEW_MAC);
        verify(radius).deleteHotspotUser(isNull(), eq(OLD_MAC), isNull());
    }

    @Test
    void aPackageSharedBySeveralDevicesKeepsThePreviousOne() throws Exception {
        HotspotSession session = paidSession(BusinessTime.nowEat().plusHours(3));
        session.setConcurrentUserLimit(10);

        service().moveToDevice(session, NEW_MAC);

        assertThat(session.getMacAddress()).isEqualTo(NEW_MAC);
        verify(radius, never()).deleteHotspotUser(any(), any(), any());
    }

    @Test
    void everyPurchaseSendsOneSmsWithTheCodeAndHowToReconnect() throws Exception {
        HotspotSession session = paidSession(LocalDateTime.of(2026, 11, 4, 8, 39));
        UUID paymentId = UUID.fromString("65a06608-2d46-45b4-ada5-c487f052f80a");

        service().queuePurchaseSmsAfterCommit(session, RECEIPT, paymentId);

        ArgumentCaptor<SmsService.SmsRequest> sent = ArgumentCaptor.forClass(SmsService.SmsRequest.class);
        verify(sms).enqueue(sent.capture());
        assertThat(sent.getValue().content()).isEqualTo("Wi-Fi code F5C8B8B5, valid to 04/11 08:39. Cut off? On the "
                + "Wi-Fi page tap Already paid? and enter your phone and M-Pesa code UK3PC0ENZQ.");
        assertThat(sent.getValue().content().length()).isLessThanOrEqualTo(160); // one SMS part
        assertThat(sent.getValue().phone()).isEqualTo("254180148801");
        assertThat(sent.getValue().companyCode()).isEqualTo("CMP-BST-002");
        assertThat(sent.getValue().dedupeKey()).isEqualTo("hotspot-code:" + paymentId); // a retried activation sends nothing more
    }
}
