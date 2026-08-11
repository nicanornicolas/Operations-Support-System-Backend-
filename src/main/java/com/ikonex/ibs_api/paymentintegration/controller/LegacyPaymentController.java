package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.service.UnifiedPaymentCallbackService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class LegacyPaymentController {

    private final UnifiedPaymentCallbackService unifiedPaymentCallbackService;

    @PostMapping("/mpesa/callback")
    public ResponseEntity<String> legacyMpesaCallback(@RequestBody MpesaCallbackDto callbackDto) {
        log.info("M-Pesa callback received on LEGACY endpoint /api/payments/mpesa/callback - forwarding to unified service");
        unifiedPaymentCallbackService.processCallback(callbackDto);
        return ResponseEntity.ok("OK");
    }
}
