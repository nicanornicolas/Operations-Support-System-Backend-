package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.notification.service.SmsSendResult;
import com.ikonex.ibs_api.notification.service.SmsSenderService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Sends queued SMS, one company at a time, and records what the provider said.
 * <p>
 * Runs every 15 seconds and sends at most sms.dispatch.batch-size messages per company per
 * run (default 50, so about 200 a minute): a site outage with hundreds of affected customers
 * drains in a few minutes without tripping the provider's rate limits.
 * <p>
 * With sms.enabled=false (the default) nothing is sent; queued rows age out to EXPIRED.
 * A refused message is retried after 1 and then 5 minutes when the cause can clear up
 * (balance, routing, provider down), and marked FAILED at once when it cannot (bad number,
 * sender name not approved).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SmsDispatcher {

    /** Seconds to wait before attempt 2, attempt 3, ... */
    private static final int[] RETRY_DELAYS_SECONDS = {60, 300};

    private final SmsQueueStore store;
    private final SmsSenderService sender;
    private final TenantRunner tenantRunner;

    @Value("${sms.enabled:${SMS_ENABLED:false}}")
    private boolean enabled;

    @Value("${sms.dispatch.batch-size:50}")
    private int batchSize;

    /** Most SMS one company may send in a day (Nairobi time); 0 = no limit. Owner decision 2026-10-08: 1000. */
    @Value("${sms.daily-limit-per-company:${SMS_DAILY_LIMIT_PER_COMPANY:1000}}")
    private int dailyLimit;

    @Value("${sms.dispatch.max-attempts:3}")
    private int maxAttempts;

    @Value("${sms.dispatch.max-queue-age-minutes:120}")
    private int maxQueueAgeMinutes;

    @Scheduled(fixedDelayString = "${sms.dispatch.interval-ms:15000}", initialDelayString = "${sms.dispatch.initial-delay-ms:30000}")
    public void dispatch() {
        tenantRunner.forEachTenant("job:sms-dispatch", company -> dispatchFor(company.getId(), company.getCode()));
    }

    void dispatchFor(UUID tenantId, String companyCode) {
        int expired = store.expireStale(tenantId, maxQueueAgeMinutes);
        if (expired > 0) {
            log.warn("[SMS] {} message(s) for {} expired unsent (sending {}).", expired, companyCode,
                    enabled ? "was failing" : "is switched off");
        }
        if (!enabled) {
            return;
        }
        int allowance = batchSize;
        if (dailyLimit > 0) {
            int left = dailyLimit - store.sentToday(tenantId);
            if (left <= 0) {
                // Waiting messages stay queued; any still unsent after the queue age limit expire.
                log.warn("[SMS] {} has reached its daily limit of {} SMS; nothing more is sent today.",
                        companyCode, dailyLimit);
                return;
            }
            allowance = Math.min(batchSize, left);
        }
        List<SmsQueueStore.Claimed> batch = store.claim(tenantId, allowance);
        for (SmsQueueStore.Claimed message : batch) {
            SmsSendResult result;
            try {
                result = sender.sendSms(message.phone(), message.content());
            } catch (RuntimeException ex) {
                // The sender is meant to report failures, not throw; if it does, we cannot tell
                // whether the message left, so it is not resent.
                result = SmsSendResult.rejected("SenderError", "Sender failed: " + ex.getClass().getSimpleName());
            }
            if (result.accepted()) {
                store.markSent(message.id(), result);
            } else if (result.retryable() && message.attempts() < maxAttempts) {
                int delay = RETRY_DELAYS_SECONDS[Math.min(message.attempts() - 1, RETRY_DELAYS_SECONDS.length - 1)];
                store.markRetry(message.id(), result, delay);
            } else {
                store.markFailed(message.id(), result);
                log.warn("[SMS] message {} for {} failed: {}", message.id(), companyCode, result.error());
            }
        }
        if (!batch.isEmpty()) {
            log.info("[SMS] {}: processed {} queued message(s)", companyCode, batch.size());
        }
    }
}
