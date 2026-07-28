package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentRequest;
import com.ikonex.ibs_api.paymentintegration.dto.TriggerPaymentResponse;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class TriggerPaymentServiceTest {

    @Mock
    private TriggerPaymentRepository triggerPaymentRepository;

    @Mock
    private NetPackageRepository netPackageRepository;

    @Mock
    private MpesaService mpesaService;

    @Mock
    private HotspotSessionService hotspotSessionService;

    @InjectMocks
    private TriggerPaymentService triggerPaymentService;

    private NetPackage hotspotPackage;

    @BeforeEach
    void setUp() {
        hotspotPackage = NetPackage.builder()
                .idxno(1L)
                .packageName("Hotspot Package")
                .price(BigDecimal.valueOf(50))
                .activeStatus(true)
                .build();
    }

    @Test
    void testTriggerPayment_PersistsCheckoutRequestId() {
        TriggerPaymentRequest request = new TriggerPaymentRequest();
        request.setPackageId(1L);
        request.setCustomerNumber("0712345678");

        TriggerPayment savedInitial = TriggerPayment.builder()
                .idxno(100)
                .packageId(1)
                .customerNumber("0712345678")
                .paymentmode("mpesa")
                .issuccessfull(false)
                .build();

        StkPushResponseDto stkResponse = new StkPushResponseDto();
        stkResponse.setCheckoutRequestID("ws_CO_27072026123456789");

        when(netPackageRepository.findById(1L)).thenReturn(Optional.of(hotspotPackage));
        when(triggerPaymentRepository.save(any(TriggerPayment.class))).thenReturn(savedInitial);
        when(mpesaService.initiateStkPush(anyString(), anyString(), anyString())).thenReturn(stkResponse);

        TriggerPaymentResponse response = triggerPaymentService.triggerPayment(request);

        assertNotNull(response);
        verify(triggerPaymentRepository, atLeastOnce()).save(argThat(p -> 
            "ws_CO_27072026123456789".equals(p.getCheckoutRequestId())
        ));
    }

    @Test
    void testHandleCallback_MatchesByCheckoutRequestIdFirst() {
        MpesaCallbackDto callbackDto = createMockCallback("ws_CO_27072026123456789", 0, "0712345678", 50);

        TriggerPayment existing = TriggerPayment.builder()
                .idxno(100)
                .packageId(1)
                .customerNumber("0712345678")
                .checkoutRequestId("ws_CO_27072026123456789")
                .issuccessfull(false)
                .build();

        com.ikonex.ibs_api.networkdevice.entity.HotspotSession mockSession = mock(com.ikonex.ibs_api.networkdevice.entity.HotspotSession.class);
        when(mockSession.getVoucherCode()).thenReturn("VOUCHER123");
        when(hotspotSessionService.activateSession(anyString(), any(), any())).thenReturn(mockSession);

        when(triggerPaymentRepository.findByCheckoutRequestId("ws_CO_27072026123456789"))
                .thenReturn(Optional.of(existing));

        triggerPaymentService.handleCallback(callbackDto);

        assertTrue(existing.getIssuccessfull());
        verify(triggerPaymentRepository, times(2)).save(existing);
        verify(hotspotSessionService, times(1)).activateSession(eq("0712345678"), any(), any());
    }

    @Test
    void testHandleCallback_FuzzyFallbackAndBackfillsCheckoutRequestId() {
        MpesaCallbackDto callbackDto = createMockCallback("ws_CO_27072026123456789", 0, "254712345678", 50);

        TriggerPayment existing = TriggerPayment.builder()
                .idxno(100)
                .packageId(1)
                .customerNumber("0712345678")
                .checkoutRequestId(null)
                .issuccessfull(false)
                .build();

        com.ikonex.ibs_api.networkdevice.entity.HotspotSession mockSession = mock(com.ikonex.ibs_api.networkdevice.entity.HotspotSession.class);
        when(mockSession.getVoucherCode()).thenReturn("VOUCHER123");
        when(hotspotSessionService.activateSession(anyString(), any(), any())).thenReturn(mockSession);

        // Find by checkoutRequestId returns empty
        when(triggerPaymentRepository.findByCheckoutRequestId("ws_CO_27072026123456789"))
                .thenReturn(Optional.empty());

        // Find by phone returns the unmatched payment
        when(triggerPaymentRepository.findOldestUnsuccessfulByPhoneLast9("712345678"))
                .thenReturn(Optional.of(existing));

        triggerPaymentService.handleCallback(callbackDto);

        assertTrue(existing.getIssuccessfull());
        assertEquals("ws_CO_27072026123456789", existing.getCheckoutRequestId());
        verify(triggerPaymentRepository, times(2)).save(existing);
        verify(hotspotSessionService, times(1)).activateSession(eq("0712345678"), any(), any());
    }

    private MpesaCallbackDto createMockCallback(String checkoutRequestId, int resultCode, String phoneNumber, double amount) {
        MpesaCallbackDto dto = new MpesaCallbackDto();
        MpesaCallbackDto.Body body = new MpesaCallbackDto.Body();
        MpesaCallbackDto.StkCallback callback = new MpesaCallbackDto.StkCallback();
        callback.setCheckoutRequestID(checkoutRequestId);
        callback.setResultCode(resultCode);
        callback.setResultDesc("Success");

        MpesaCallbackDto.CallbackMetadata metadata = new MpesaCallbackDto.CallbackMetadata();
        metadata.setItem(new ArrayList<>());

        MpesaCallbackDto.CallbackItem itemReceipt = new MpesaCallbackDto.CallbackItem();
        itemReceipt.setName("MpesaReceiptNumber");
        itemReceipt.setValue("LKJHGFDSA");
        metadata.getItem().add(itemReceipt);

        MpesaCallbackDto.CallbackItem itemPhone = new MpesaCallbackDto.CallbackItem();
        itemPhone.setName("PhoneNumber");
        itemPhone.setValue(phoneNumber);
        metadata.getItem().add(itemPhone);

        MpesaCallbackDto.CallbackItem itemAmount = new MpesaCallbackDto.CallbackItem();
        itemAmount.setName("Amount");
        itemAmount.setValue(amount);
        metadata.getItem().add(itemAmount);

        callback.setCallbackMetadata(metadata);
        body.setStkCallback(callback);
        dto.setBody(body);
        return dto;
    }
}
