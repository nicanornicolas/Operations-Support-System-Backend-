package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class UnifiedPaymentCallbackService {

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final HotspotSessionService hotspotSessionService;
    private final PaymentService paymentService;

    @Transactional
    public void processCallback(MpesaCallbackDto callbackDto) {
        if (callbackDto == null || callbackDto.getBody() == null || callbackDto.getBody().getStkCallback() == null) {
            throw new ApiException("Invalid M-Pesa callback payload", HttpStatus.BAD_REQUEST);
        }

        var stkCallback = callbackDto.getBody().getStkCallback();
        String checkoutRequestId = stkCallback.getCheckoutRequestID();

        if (checkoutRequestId == null || checkoutRequestId.isBlank()) {
            throw new ApiException("CheckoutRequestID is required", HttpStatus.BAD_REQUEST);
        }

        log.info("[CALLBACK] Processing unified callback for CheckoutRequestID: {}", checkoutRequestId);

        // Try Hotspot payment first (check TriggerPayment table)
        Optional<TriggerPayment> hotspotPayment =
                triggerPaymentRepository.findByCheckoutRequestId(checkoutRequestId);
        if (hotspotPayment.isPresent()) {
            log.info("[CALLBACK] Routing to HOTSPOT payment handler");
            handleHotspotCallback(hotspotPayment.get(), callbackDto);
            return;
        }

        // Try PPPoE payment (check PppoePayment table)
        Optional<PppoePayment> pppoePayment =
                pppoePaymentRepository.findByCheckoutRequestId(checkoutRequestId);
        if (pppoePayment.isPresent()) {
            log.info("[CALLBACK] Routing to PPPoE payment handler");
            paymentService.handleCallback(callbackDto);
            return;
        }

        log.error("[CALLBACK] ORPHANED CALLBACK: No payment found for CheckoutRequestID: {}", checkoutRequestId);
        throw new ApiException("Payment not found for checkout: " + checkoutRequestId, HttpStatus.NOT_FOUND);
    }

    private void handleHotspotCallback(TriggerPayment payment, MpesaCallbackDto callbackDto) {
        var stkCallback = callbackDto.getBody().getStkCallback();
        int resultCode = stkCallback.getResultCode();
        boolean isSuccessful = resultCode == 0;

        log.info("[CALLBACK] Hotspot payment {} - ResultCode: {} Desc: {}",
                payment.getIdxno(), resultCode, stkCallback.getResultDesc());

        String mpesaRefTemp = null;
        String phoneTemp = null;
        java.math.BigDecimal amountTemp = java.math.BigDecimal.ZERO;

        if (isSuccessful && stkCallback.getCallbackMetadata() != null) {
            for (var item : stkCallback.getCallbackMetadata().getItem()) {
                switch (item.getName()) {
                    case "MpesaReceiptNumber" -> mpesaRefTemp = String.valueOf(item.getValue());
                    case "PhoneNumber" -> phoneTemp = PhoneUtil.normalizePhone(String.valueOf(item.getValue()));
                    case "Amount" -> amountTemp = new java.math.BigDecimal(String.valueOf(item.getValue()));
                }
            }
        }

        payment.setIssuccessfull(isSuccessful);
        triggerPaymentRepository.save(payment);
        log.info("[CALLBACK] Hotspot payment {} marked issuccessfull={}", payment.getIdxno(), isSuccessful);

        if (isSuccessful && phoneTemp != null) {
            try {
                var session = hotspotSessionService.activateSession(phoneTemp, mpesaRefTemp, amountTemp);
                payment.setVoucherCode(session.getVoucherCode());
                triggerPaymentRepository.save(payment);
                log.info("[CALLBACK] Hotspot session activated — voucher: {}, phone: {}, ref: {}",
                        session.getVoucherCode(), phoneTemp, mpesaRefTemp);
            } catch (Exception e) {
                log.error("[CALLBACK] Failed to activate hotspot session: {}", e.getMessage(), e);
            }
        }
    }
}
