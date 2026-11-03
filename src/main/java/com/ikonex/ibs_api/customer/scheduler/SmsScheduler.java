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
    private final com.ikonex.ibs_api.customer.repository.PppoePackageRepository pppoePackageRepository;
    private final com.ikonex.ibs_api.customer.service.PppoeSelfRenewalService renewalService;
    private final com.ikonex.ibs_api.customer.repository.PppoeAccountRepository pppoeAccountRepository;

    @org.springframework.beans.factory.annotation.Value("${sms.pppoe-reminders.enabled:${SMS_PPPOE_REMINDERS_ENABLED:true}}")
    private boolean remindersEnabled;

    private static final java.time.format.DateTimeFormatter DAY = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH);

    /**
     * PPPoE renewal reminders at 09:00 (owner decision 2026-11-03): 3 days before the end, the day
     * before, the morning after service stopped, and once 3 days later. Each says how to pay: the
     * amount, the paybill and the customer's account number, and the "Renew my internet" link. A
     * subscription's expiry date is the day service stops, at midnight at its start.
     */
    @Scheduled(cron = "${sms.pppoe-reminders.cron:0 0 9 * * *}", zone = "Africa/Nairobi")
    public void sendExpiryAlerts() {
        if (!remindersEnabled) {
            // Owner decision 2026-10-07: reminders are real SMS. This switch stops them alone.
            log.debug("[Scheduler] PPPoE expiry SMS reminders are switched off (sms.pppoe-reminders.enabled)");
            return;
        }
        log.info("[Scheduler] Queueing PPPoE expiry alerts...");
        LocalDate today = LocalDate.now(com.ikonex.ibs_api.common.util.BusinessTime.EAT_ZONE);
        tenantRunner.forEachTenant("job:pppoe-expiry-sms", company -> sendExpiryAlerts(company.getId(), company.getName(), today));
    }

    void sendExpiryAlerts(UUID tenantId, String companyName, LocalDate today) {
        String from = companyName == null || companyName.isBlank() ? "" : companyName.trim() + ": ";
        var running = java.util.List.of(PppoeSubscriptionStatus.ACTIVE);
        var endedOrNot = java.util.Arrays.asList(PppoeSubscriptionStatus.ACTIVE, PppoeSubscriptionStatus.EXPIRED);
        pppoeSubscriptionRepository.findByExpiryDateAndStatusInAndTenantId(today.plusDays(3), running, tenantId)
                .forEach(sub -> send(sub, "Renewal Reminder", from + "your internet" + packageOf(sub) + " ends at midnight on "
                        + DAY.format(sub.getExpiryDate().minusDays(1)) + "." + howToPay(sub, "Renew")));
        pppoeSubscriptionRepository.findByExpiryDateAndStatusInAndTenantId(today.plusDays(1), running, tenantId)
                .forEach(sub -> send(sub, "Final Reminder", from + "your internet" + packageOf(sub)
                        + " ends tonight at midnight." + howToPay(sub, "Renew")));
        pppoeSubscriptionRepository.findByExpiryDateAndStatusInAndTenantId(today, endedOrNot, tenantId)
                .forEach(sub -> send(sub, "Service Suspension", from + "your internet" + packageOf(sub)
                        + " stopped at midnight." + howToPay(sub, "To be back online at once")));
        pppoeSubscriptionRepository.findByExpiryDateAndStatusInAndTenantId(today.minusDays(3), java.util.List.of(PppoeSubscriptionStatus.EXPIRED), tenantId)
                .forEach(sub -> send(sub, "Reconnect Reminder", from + "your internet has been off since "
                        + DAY.format(sub.getExpiryDate()) + "." + howToPay(sub, "To reconnect")));
    }

    private String packageOf(PppoeSubscription subscription) {
        return subscription.getPackageId() == null ? ""
                : pppoePackageRepository.findById(subscription.getPackageId()).map(p -> " (" + p.getName() + ")").orElse("");
    }

    /** " Renew: pay KES 1500 to Paybill 4328053, Account BDK0069, or open <link>." (no paybill: the link only) */
    String howToPay(PppoeSubscription subscription, String lead) {
        // by id: the job runs outside a persistence session, and the account link loads lazily
        var account = subscription.getAccount() == null ? null
                : pppoeAccountRepository.findById(subscription.getAccount().getId()).orElse(null);
        var pay = renewalService.instructionsFor(account, subscription);
        if (pay == null) {
            return " " + lead + ": contact us.";
        }
        String amount = pay.price() == null ? "" : " KES " + pay.price().stripTrailingZeros().toPlainString();
        if (pay.paybill() == null) {
            return " " + lead + ": pay" + amount + " at " + pay.renewUrl();
        }
        return " " + lead + ": pay" + amount + " to Paybill " + pay.paybill() + ", Account " + pay.accountNumber()
                + ", or open " + pay.renewUrl();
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
