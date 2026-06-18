package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.PppoeAlertConfig;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAlertConfigRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.SmsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class SmsScheduler {
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoeAlertConfigRepository pppoeAlertConfigRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final SmsService smsService;

    @Scheduled(cron = "0 0 9 * * *")
    public void sendExpiryAlerts() {
        log.info("[Scheduler] Sending PPPoE expiry alerts...");
        LocalDate today = LocalDate.now();
        // Get all active subscriptions
        pppoeSubscriptionRepository.findByExpiryDateLessThanEqualAndStatus(today.plusDays(30), PppoeSubscriptionStatus.ACTIVE)
                .forEach(subscription -> {
                    // Calculate days remaining
                    long daysRemaining = ChronoUnit.DAYS.between(today, subscription.getExpiryDate());
                    // Get customer alert config or use default (3 days)
                    PppoeAlertConfig config = pppoeAlertConfigRepository.findByCustomerId(subscription.getCustomerId())
                            .orElse(PppoeAlertConfig.builder().notifyDays(3).build());
                    if (daysRemaining > 0 && daysRemaining <= config.getNotifyDays()) {
                        // Get phone number from PppoePayment or Customer (we'll just log for now)
                        pppoeAccountRepository.findByCustomerId(subscription.getCustomerId())
                                .forEach(account -> {
                                    log.info("Sending alert for subscription {} ({} days remaining)", subscription.getId(), daysRemaining);
                                    // If we had phone number stored, we'd call smsService.sendExpiryAlert
                                });
                    }
                });
    }
}
