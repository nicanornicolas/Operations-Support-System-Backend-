package com.ikonex.ibs_api.paymentintegration.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Paybill register lines are kept 90 days (owner decision 2026-11-06). A renewal a line led to
 * stays in the PPPoE payments for good; only the register's copy of Safaricom's message goes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaybillTransactionRetention {

    private final PaybillTransactionRegister register;

    @Value("${paybill.register.retention-days:90}")
    private int retentionDays;

    @Scheduled(cron = "${paybill.register.retention-cron:0 45 3 * * *}", zone = "Africa/Nairobi")
    public void run() {
        try {
            int deleted = register.purge(retentionDays);
            log.info("PAYBILL_REGISTER_RETENTION deleted={} older_than_days={}", deleted, retentionDays);
        } catch (RuntimeException ex) {
            log.error("PAYBILL_REGISTER_RETENTION failed: {}", ex.getMessage(), ex);
        }
    }
}
