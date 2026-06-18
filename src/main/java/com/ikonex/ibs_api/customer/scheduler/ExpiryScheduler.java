package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

@Slf4j
@Component
@RequiredArgsConstructor
public class ExpiryScheduler {
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;

    @Scheduled(cron = "0 0 0 * * *")
    @Transactional
    public void markExpiredUsers() {
        log.info("[Scheduler] Marking expired PPPoE subscriptions...");
        LocalDate today = LocalDate.now();
        pppoeSubscriptionRepository.findByExpiryDateLessThanEqualAndStatus(today, PppoeSubscriptionStatus.ACTIVE).forEach(subscription -> {
            subscription.setStatus(PppoeSubscriptionStatus.EXPIRED);
            pppoeSubscriptionRepository.save(subscription);
        });
    }
}
