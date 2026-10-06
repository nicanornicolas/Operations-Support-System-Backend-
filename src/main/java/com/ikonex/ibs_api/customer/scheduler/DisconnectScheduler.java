package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.MikrotikService;
import com.ikonex.ibs_api.radius.coa.CoaResult;
import com.ikonex.ibs_api.radius.coa.RadiusCoaService;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class DisconnectScheduler {
    private static final long LOCK_ID = 2026072702L;
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");
    private static final int RETRY_DEBOUNCE_MINUTES = 2;

    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final MikrotikService mikrotikService;
    private final RadiusCoaService radiusCoaService;
    private final com.ikonex.ibs_api.customer.service.RadiusUserService radiusUserService;
    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    @Scheduled(cron = "0 */5 * * * *")
    public void disconnectExpiredUsers() {
        if (!tryLock()) {
            log.info("[Scheduler] PPPoE disconnect skipped because another instance holds the lock");
            return;
        }
        log.info("[Scheduler] Disconnecting expired PPPoE users...");
        try {
            LocalDateTime now = LocalDateTime.now(EAT_ZONE);
            LocalDate today = LocalDate.now(EAT_ZONE);
            tenantRunner.forEachTenant("job:pppoe-disconnect", company -> {
                processExpiredSubscriptionPass(company, today, now);
                processDisconnectRetryPass(company, now);
            });
        } finally {
            unlock();
        }
    }

    public void processExpiredSubscriptionPass(Company company, LocalDate today, LocalDateTime now) {
        pppoeSubscriptionRepository.findByExpiryDateLessThanEqualAndStatusAndTenantId(
                today, PppoeSubscriptionStatus.ACTIVE, company.getId()).forEach(subscription -> {
            List<PppoeAccount> accountsToProcess = accountsFor(subscription);
            boolean alreadyAttempted = accountsToProcess.stream().anyMatch(account -> account.getDisconnectAttemptedAt() != null);
            if (!alreadyAttempted) {
                subscription.setStatus(PppoeSubscriptionStatus.EXPIRED);
                subscription.setIsActive(false);
                pppoeSubscriptionRepository.save(subscription);
                accountsToProcess.forEach(account -> {
                    account.setStatus(com.ikonex.ibs_api.customer.enums.PppoeAccountStatus.SUSPENDED);
                    account.setIsActive(false);
                    account.setDisconnectAttemptedAt(now);
                    account.setDisconnectAttemptCount(account.getDisconnectAttemptCount() == null ? 0 : account.getDisconnectAttemptCount());
                    pppoeAccountRepository.save(account);
                    radiusUserService.disableUser(account.getUsername());
                });
            }
        });
    }

    public void processDisconnectRetryPass(Company company, LocalDateTime now) {
        pppoeAccountRepository.findByStatusAndCompanyIdIgnoreCaseAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull(
                com.ikonex.ibs_api.customer.enums.PppoeAccountStatus.SUSPENDED, company.getCode()
        ).stream()
                .filter(account -> account.getDisconnectAttemptedAt().isBefore(now.minusMinutes(RETRY_DEBOUNCE_MINUTES)))
                .forEach(account -> {
                    int attempt = account.getDisconnectAttemptCount() == null ? 1 : account.getDisconnectAttemptCount() + 1;
                    account.setDisconnectAttemptCount(attempt);
                    log.warn("PPPoE disconnect retry {} for user {}", attempt, account.getUsername());
                    try {
                        disconnectWithCoaFallback(account);
                        account.setDisconnectConfirmedAt(now);
                        log.info("PPPoE disconnect confirmed for user {} on retry {}", account.getUsername(), attempt);
                    } catch (Exception ex) {
                        log.warn("PPPoE disconnect retry {} failed for user {}: {}", attempt, account.getUsername(), ex.getMessage());
                    } finally {
                        pppoeAccountRepository.save(account);
                    }
                });
    }

    private List<PppoeAccount> accountsFor(PppoeSubscription subscription) {
        if (subscription.getAccount() != null && subscription.getAccount().getId() != null) {
            return pppoeAccountRepository.findById(subscription.getAccount().getId())
                    .map(java.util.Collections::singletonList)
                    .orElse(java.util.Collections.emptyList());
        }
        return pppoeAccountRepository.findByCustomerId(subscription.getCustomerId());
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
            log.warn("[Scheduler] PPPoE disconnect advisory lock unavailable, running without distributed lock: {}", ex.getMessage());
            return true;
        }
    }

    private void unlock() {
        try {
            jdbcTemplate.queryForObject("SELECT pg_advisory_unlock(?)", Boolean.class, LOCK_ID);
        } catch (Exception ex) {
            log.warn("[Scheduler] PPPoE disconnect advisory unlock failed: {}", ex.getMessage());
        }
    }
}
