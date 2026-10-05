package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.MikrotikService;
import com.ikonex.ibs_api.radius.coa.CoaResult;
import com.ikonex.ibs_api.radius.coa.RadiusCoaService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class ExpiryScheduler {
    private static final long LOCK_ID = 2026072701L;

    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final MikrotikService mikrotikService;
    private final RadiusCoaService radiusCoaService;
    private final com.ikonex.ibs_api.customer.service.RadiusUserService radiusUserService;
    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    @Scheduled(cron = "0 0 0 * * *")
    public void markExpiredUsers() {
        if (!tryLock()) {
            log.info("[Scheduler] PPPoE expiry skipped because another instance holds the lock");
            return;
        }
        log.info("[Scheduler] Marking expired PPPoE subscriptions...");
        try {
            LocalDate today = LocalDate.now();
            tenantRunner.forEachTenant("job:pppoe-expiry", company -> markExpiredUsers(company.getId(), today));
        } finally {
            unlock();
        }
    }

    private void markExpiredUsers(UUID tenantId, LocalDate today) {
        List<PppoeAccount> accountsToDisconnect = new ArrayList<>();
        pppoeSubscriptionRepository.findByExpiryDateLessThanEqualAndStatusAndTenantId(
                today, PppoeSubscriptionStatus.ACTIVE, tenantId).forEach(subscription -> {
            subscription.setStatus(PppoeSubscriptionStatus.EXPIRED);
            subscription.setIsActive(false);
            pppoeSubscriptionRepository.save(subscription);
            List<PppoeAccount> accountsToProcess;
            if (subscription.getAccount() != null && subscription.getAccount().getId() != null) {
                accountsToProcess = pppoeAccountRepository.findById(subscription.getAccount().getId())
                        .map(java.util.Collections::singletonList)
                        .orElse(java.util.Collections.emptyList());
            } else {
                accountsToProcess = pppoeAccountRepository.findByCustomerId(subscription.getCustomerId());
            }
            accountsToProcess.forEach(account -> {
                account.setStatus(PppoeAccountStatus.SUSPENDED);
                account.setIsActive(false);
                pppoeAccountRepository.save(account);
                radiusUserService.disableUser(account.getUsername());
                accountsToDisconnect.add(account);
            });
        });
        accountsToDisconnect.forEach(this::disconnectWithCoaFallback);
    }

    private void disconnectWithCoaFallback(PppoeAccount account) {
        log.info("CoA disconnect attempted before MikroTik fallback for user {}", account.getUsername());
        CoaResult result = radiusCoaService.disconnectSession(account.getUsername(), account.getRouterIp(), null);
        if (result == CoaResult.ACK) {
            log.info("CoA disconnect confirmed for user {}", account.getUsername());
            return;
        }
        log.warn("CoA disconnect failed for user {} with {}. Falling back to MikroTik API.", account.getUsername(), result);
        mikrotikService.disconnectUser(account);
    }

    private boolean tryLock() {
        try {
            Boolean locked = jdbcTemplate.queryForObject("SELECT pg_try_advisory_lock(?)", Boolean.class, LOCK_ID);
            return Boolean.TRUE.equals(locked);
        } catch (Exception ex) {
            log.warn("[Scheduler] PPPoE expiry advisory lock unavailable, running without distributed lock: {}", ex.getMessage());
            return true;
        }
    }

    private void unlock() {
        try {
            jdbcTemplate.queryForObject("SELECT pg_advisory_unlock(?)", Boolean.class, LOCK_ID);
        } catch (Exception ex) {
            log.warn("[Scheduler] PPPoE expiry advisory unlock failed: {}", ex.getMessage());
        }
    }
}
