package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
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
    private final CustomerRepository customerRepository;
    private final CustomerUserRepository customerUserRepository;
    private final SmsService smsService;

    @Scheduled(cron = "0 0 9 * * *")
    public void sendExpiryAlerts() {
        log.info("[Scheduler] Sending PPPoE expiry alerts...");
        LocalDate today = LocalDate.now();
        pppoeSubscriptionRepository.findByExpiryDateLessThanEqualAndStatus(today.plusDays(30), PppoeSubscriptionStatus.ACTIVE)
                .forEach(subscription -> {
                    long daysRemaining = ChronoUnit.DAYS.between(today, subscription.getExpiryDate());
                    if (daysRemaining == 10) {
                        send(subscription, "Final Warning",
                                "Final Warning: your PPPoE subscription expires in 10 days. Please renew to avoid interruption.");
                    } else if (daysRemaining == 8) {
                        send(subscription, "Renewal Reminder",
                                "Renewal Reminder: your PPPoE subscription expires in 8 days. Please renew early.");
                    } else if (daysRemaining == 0) {
                        send(subscription, "Service Suspension",
                                "Service Suspension: your PPPoE subscription expires today. Zima notice: service will be suspended unless renewed.");
                    }
                });
    }

    private void send(PppoeSubscription subscription, String type, String message) {
        customerUserRepository.findByUserid(subscription.getCustomerId().toString())
                .map(CustomerUser::getUsername)
                .flatMap(customerRepository::findByUsername)
                .map(com.ikonex.ibs_api.customer.entity.Customer::getPhoneNumber)
                .filter(phone -> phone != null && !phone.isBlank())
                .ifPresentOrElse(
                        phone -> smsService.sendPppoeNotification(phone, type, message),
                        () -> log.warn("Skipping PPPoE {} SMS for subscription {} because Customer phone is missing",
                                type, subscription.getId()));
    }
}
