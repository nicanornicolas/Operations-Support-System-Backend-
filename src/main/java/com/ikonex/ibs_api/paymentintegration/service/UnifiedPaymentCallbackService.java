package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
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
    private final HotspotRadiusService hotspotRadiusService;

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
        String resultDesc = stkCallback.getResultDesc();

        if (Boolean.TRUE.equals(payment.getIssuccessfull()) || "COMPLETED".equals(payment.getStatus())) {
            log.warn("[CALLBACK] Duplicate Hotspot callback ignored for CheckoutID: {}", payment.getCheckoutRequestId());
            return;
        }

        if (resultCode == 0) {
            String mpesaReceipt = null;
            try {
                if (stkCallback.getCallbackMetadata() != null) {
                    for (var item : stkCallback.getCallbackMetadata().getItem()) {
                        if ("MpesaReceiptNumber".equals(item.getName())) {
                            mpesaReceipt = String.valueOf(item.getValue());
                            break;
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("[CALLBACK] Could not extract M-Pesa receipt: {}", e.getMessage());
            }

            String phone = PhoneUtil.normalizePhone(payment.getCustomerNumber());
            String voucher = payment.getVoucherCode() != null ? payment.getVoucherCode() : phone;
            int durationSeconds = 3600;
            String rateLimit = "10M/10M";

            try {
                hotspotRadiusService.provisionHotspotSubscriber(
                        phone, null, voucher, durationSeconds, rateLimit);
            } catch (Exception e) {
                log.error("[CALLBACK] Hotspot RADIUS Provisioning Failed for CheckoutID: {}", payment.getCheckoutRequestId(), e);
                payment.setIssuccessfull(false);
                payment.setStatus("PAID_PROVISIONING_FAILED");
                payment.setMpesaReceipt(mpesaReceipt);
                triggerPaymentRepository.save(payment);
                throw new RuntimeException("Hotspot RADIUS provisioning failed", e);
            }

            try {
                if (hotspotSessionService != null && mpesaReceipt != null) {
                    java.math.BigDecimal amount = java.math.BigDecimal.ZERO;
                    if (stkCallback.getCallbackMetadata() != null) {
                        for (var item : stkCallback.getCallbackMetadata().getItem()) {
                            if ("Amount".equals(item.getName())) {
                                amount = new java.math.BigDecimal(String.valueOf(item.getValue()));
                                break;
                            }
                        }
                    }
                    var session = hotspotSessionService.activateSession(phone, mpesaReceipt, amount);
                    if (session != null && session.getVoucherCode() != null) {
                        payment.setVoucherCode(session.getVoucherCode());
                    }
                }
            } catch (Exception sessionEx) {
                log.warn("[CALLBACK] HotspotSession activation warning (RADIUS provisioned successfully): {}", sessionEx.getMessage());
            }

            payment.setMpesaReceipt(mpesaReceipt);
            payment.setIssuccessfull(true);
            payment.setStatus("COMPLETED");
            triggerPaymentRepository.save(payment);

            log.info("[CALLBACK] Hotspot Payment & RADIUS Provisioning COMPLETED successfully for Phone: {}, Receipt: {}", phone, mpesaReceipt);

        } else {
            payment.setIssuccessfull(false);
            payment.setStatus("FAILED: " + resultDesc);
            triggerPaymentRepository.save(payment);
            log.warn("[CALLBACK] Hotspot Payment Failed for CheckoutID: {}. Reason: {}", payment.getCheckoutRequestId(), resultDesc);
        }
    }
}
