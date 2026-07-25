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

        // Query only subscriptions expiring exactly in 10 days
        pppoeSubscriptionRepository.findByExpiryDateAndStatus(today.plusDays(10), PppoeSubscriptionStatus.ACTIVE)
                .forEach(subscription -> send(subscription, "Final Warning",
                        "Final Warning: your PPPoE subscription expires in 10 days. Please renew to avoid interruption."));

        // Query only subscriptions expiring exactly in 8 days
        pppoeSubscriptionRepository.findByExpiryDateAndStatus(today.plusDays(8), PppoeSubscriptionStatus.ACTIVE)
                .forEach(subscription -> send(subscription, "Renewal Reminder",
                        "Renewal Reminder: your PPPoE subscription expires in 8 days. Please renew early."));

        // Query only subscriptions expiring today (status can be ACTIVE or EXPIRED)
        pppoeSubscriptionRepository.findByExpiryDateAndStatusIn(today, java.util.Arrays.asList(PppoeSubscriptionStatus.ACTIVE, PppoeSubscriptionStatus.EXPIRED))
                .forEach(subscription -> send(subscription, "Service Suspension",
                        "Service Suspension: your PPPoE subscription expires today. Zima notice: service will be suspended unless renewed."));
    }

    private void send(PppoeSubscription subscription, String type, String message) {
        java.util.Optional<CustomerUser> customerUserOpt = java.util.Optional.empty();
        if (subscription.getCustomerIdxno() != null) {
            customerUserOpt = customerUserRepository.findById(subscription.getCustomerIdxno());
        }
        if (customerUserOpt.isEmpty()) {
            customerUserOpt = customerUserRepository.findByUserid(subscription.getCustomerId().toString());
        }

        customerUserOpt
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
