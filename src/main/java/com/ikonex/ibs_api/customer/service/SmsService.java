package com.ikonex.ibs_api.customer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class SmsService {
    public void sendExpiryAlert(String phoneNumber, int daysRemaining) {
        // In a real implementation, you'd call an SMS provider
        log.info("Sending expiry alert to {}: {} days remaining on subscription", phoneNumber, daysRemaining);
    }

    public void sendPppoeNotification(String phoneNumber, String notificationType, String message) {
        log.info("Sending PPPoE {} SMS to {}: {}", notificationType, phoneNumber, message);
    }
}
