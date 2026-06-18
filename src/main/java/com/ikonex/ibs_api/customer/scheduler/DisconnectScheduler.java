package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.MikrotikService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

@Slf4j
@Component
@RequiredArgsConstructor
public class DisconnectScheduler {
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final MikrotikService mikrotikService;

    @Scheduled(cron = "0 */5 * * * *")
    public void disconnectExpiredUsers() {
        log.info("[Scheduler] Disconnecting expired PPPoE users...");
        LocalDate today = LocalDate.now();
        pppoeSubscriptionRepository.findByExpiryDateLessThanEqualAndStatus(today, PppoeSubscriptionStatus.ACTIVE).forEach(subscription -> {
            pppoeAccountRepository.findByCustomerId(subscription.getCustomerId()).forEach(account -> {
                mikrotikService.disconnectUser(account.getUsername());
            });
        });
    }
}
