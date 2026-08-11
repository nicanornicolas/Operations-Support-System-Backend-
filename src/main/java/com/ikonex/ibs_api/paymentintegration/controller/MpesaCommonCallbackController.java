package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.TriggerPaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequiredArgsConstructor
public class MpesaCommonCallbackController {

    private final PaymentService pppoePaymentService;
    private final TriggerPaymentService hotspotPaymentService;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final TriggerPaymentRepository hotspotPaymentRepository;

    @PostMapping(value = {"/api/payments/mpesa/callback", "/api/v1/payments/mpesa/callback"}, 
                 consumes = MediaType.APPLICATION_JSON_VALUE, 
                 produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> mpesaCommonCallback(@RequestBody MpesaCallbackDto callbackDto) {
        log.info("Common M-Pesa Callback received");
        
        String checkoutRequestId = null;
        if (callbackDto != null && callbackDto.getBody() != null && callbackDto.getBody().getStkCallback() != null) {
            checkoutRequestId = callbackDto.getBody().getStkCallback().getCheckoutRequestID();
        }

        if (checkoutRequestId != null && !checkoutRequestId.trim().isEmpty()) {
            boolean isPppoe = pppoePaymentRepository.findByCheckoutRequestId(checkoutRequestId).isPresent();
            boolean isHotspot = hotspotPaymentRepository.findByCheckoutRequestId(checkoutRequestId).isPresent();

            if (isPppoe && isHotspot) {
                log.warn("Ambiguity: checkoutRequestId {} exists in both PPPoE and Hotspot payments. Trying both.", checkoutRequestId);
                tryBoth(callbackDto);
            } else if (isPppoe) {
                log.info("Dispatching to PPPoE payment service for CRID: {}", checkoutRequestId);
                trySingle("PPPoE", () -> pppoePaymentService.handleCallback(callbackDto));
            } else if (isHotspot) {
                log.info("Dispatching to Hotspot payment service for CRID: {}", checkoutRequestId);
                trySingle("Hotspot", () -> hotspotPaymentService.handleCallback(callbackDto));
            } else {
                log.warn("CheckoutRequestID {} not found in either PPPoE or Hotspot records. Trying both as fallback.", checkoutRequestId);
                tryBoth(callbackDto);
            }
        } else {
            log.warn("M-Pesa callback body missing CheckoutRequestID. Trying both PPPoE and Hotspot services.");
            tryBoth(callbackDto);
        }

        return ResponseEntity.ok("OK");
    }

    private void trySingle(String handler, Runnable callbackHandler) {
        try {
            callbackHandler.run();
        } catch (Exception ex) {
            log.error("{} M-Pesa callback handler failed. Returning 200 to Safaricom; service transaction rolled back.", handler, ex);
        }
    }

    private void tryBoth(MpesaCallbackDto callbackDto) {
        boolean pppoeOk = false;
        try {
            pppoePaymentService.handleCallback(callbackDto);
            pppoeOk = true;
            log.info("PPPoE handleCallback processed the callback successfully.");
        } catch (Exception e) {
            log.error("PPPoE handleCallback failed to process callback. Transaction rolled back.", e);
        }

        boolean hotspotOk = false;
        try {
            hotspotPaymentService.handleCallback(callbackDto);
            hotspotOk = true;
            log.info("Hotspot handleCallback processed the callback successfully.");
        } catch (Exception e) {
            log.error("Hotspot handleCallback failed to process callback. Transaction rolled back.", e);
        }

        if (!pppoeOk && !hotspotOk) {
            log.warn("Both PPPoE and Hotspot handleCallback failed to process the callback.");
        }
    }
}
