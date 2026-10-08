package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.UUID;
import java.time.temporal.ChronoUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class SmsScheduler {
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final CustomerRepository customerRepository;
    private final CustomerUserRepository customerUserRepository;
    private final SmsService smsService;
    private final TenantRunner tenantRunner;

    @org.springframework.beans.factory.annotation.Value("${sms.pppoe-reminders.enabled:${SMS_PPPOE_REMINDERS_ENABLED:true}}")
    private boolean remindersEnabled;

    @Scheduled(cron = "0 0 9 * * *")
    public void sendExpiryAlerts() {
        if (!remindersEnabled) {
            // Owner decision 2026-10-07: reminders are real SMS. This switch stops them alone.
            log.debug("[Scheduler] PPPoE expiry SMS reminders are switched off (sms.pppoe-reminders.enabled)");
            return;
        }
        log.info("[Scheduler] Queueing PPPoE expiry alerts...");
        LocalDate today = LocalDate.now();
        tenantRunner.forEachTenant("job:pppoe-expiry-sms", company -> sendExpiryAlerts(company.getId(), today));
    }

    private void sendExpiryAlerts(UUID tenantId, LocalDate today) {

        // Query only subscriptions expiring exactly in 10 days
        pppoeSubscriptionRepository.findByExpiryDateAndStatusAndTenantId(today.plusDays(10), PppoeSubscriptionStatus.ACTIVE, tenantId)
                .forEach(subscription -> send(subscription, "Final Warning",
                        "Final Warning: your PPPoE subscription expires in 10 days. Please renew to avoid interruption."));

        // Query only subscriptions expiring exactly in 8 days
        pppoeSubscriptionRepository.findByExpiryDateAndStatusAndTenantId(today.plusDays(8), PppoeSubscriptionStatus.ACTIVE, tenantId)
                .forEach(subscription -> send(subscription, "Renewal Reminder",
                        "Renewal Reminder: your PPPoE subscription expires in 8 days. Please renew early."));

        // Query only subscriptions expiring today (status can be ACTIVE or EXPIRED)
        pppoeSubscriptionRepository.findByExpiryDateAndStatusInAndTenantId(today, java.util.Arrays.asList(PppoeSubscriptionStatus.ACTIVE, PppoeSubscriptionStatus.EXPIRED), tenantId)
                .forEach(subscription -> send(subscription, "Service Suspension",
                        "Service Suspension: your PPPoE subscription expires today. Zima notice: service will be suspended unless renewed."));
    }

    void send(PppoeSubscription subscription, String type, String message) {
        if (subscription.getPausedAt() != null) {
            // paused by customer care: its dates are frozen, so date-based reminders do not apply
            return;
        }
        java.util.Optional<CustomerUser> customerUserOpt = java.util.Optional.empty();
        if (subscription.getCustomerIdxno() != null) {
            customerUserOpt = customerUserRepository.findById(subscription.getCustomerIdxno());
        }
        if (customerUserOpt.isEmpty()) {
            customerUserOpt = customerUserRepository.findByUserid(subscription.getCustomerId().toString());
        }

        if (customerUserOpt.isEmpty()) {
            log.warn("Skipping PPPoE {} SMS for subscription {} because no CustomerUser could be resolved",
                    type, subscription.getId());
            return;
        }

        CustomerUser customerUser = customerUserOpt.get();

        String phone = customerRepository.findByUsername(customerUser.getUsername())
                .map(com.ikonex.ibs_api.customer.entity.Customer::getPhoneNumber)
                .filter(p -> p != null && !p.isBlank())
                .orElse(customerUser.getPhoneNumber());
        if (phone == null || phone.isBlank()) {
            log.warn("Skipping PPPoE {} SMS for subscription {} because Customer phone is missing",
                    type, subscription.getId());
            return;
        }

        // Company scope mirrors the cockpit read precedence (customer JWT/tenant
        // fallback when the scheduler runs without a user session): users company
        // first, then the backfilled legacy customers.company_id, so the persisted
        // row is always visible from /customers/{id}/sms.
        String companyId = customerUser.getCompanyId();
        if (companyId == null || companyId.isBlank()) {
            companyId = customerRepository.findByUsername(customerUser.getUsername())
                    .map(com.ikonex.ibs_api.customer.entity.Customer::getCompanyId)
                    .orElse(null);
        }

        // One reminder of each type per subscription per day, even if the job runs twice.
        smsService.enqueue(new SmsService.SmsRequest(phone, message, type, companyId, customerUser.getIdxno(),
                "pppoe-expiry:" + subscription.getId() + ":" + type + ":" + LocalDate.now()));
    }
}
