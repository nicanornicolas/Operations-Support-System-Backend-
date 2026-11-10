package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.PppoeAccountService;
import com.ikonex.ibs_api.customer.service.RadiusUserService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.PppoeSubscriptionTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Add time to, pause and resume one PPPoE subscription, by a person at the customer care desk.
 * <p>
 * PPPoE expiry is kept as a date (pppoe_subscriptions.expiry_date), so time is added in whole
 * days. Adding hours or minutes would need that column, the expiry jobs and invoicing to move
 * to a date and time.
 * <p>
 * Pause: the subscription becomes SUSPENDED with paused_at set, the account is disabled in
 * RADIUS and dropped from the router, and the days left are remembered. Resume gives exactly
 * those days back, counted from the day of resuming.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PppoeSubscriptionTimeService {

    private final PppoeSubscriptionRepository subscriptionRepository;
    private final PppoePackageRepository packageRepository;
    private final PppoeAccountService accountService;
    private final RadiusUserService radiusUserService;
    private final com.ikonex.ibs_api.customer.repository.PppoeAccountRepository accountRepository;
    private final com.ikonex.ibs_api.customer.service.MikrotikService mikrotikService;
    private final RouterScopeGuard scopeGuard;
    private final TimeAdjustmentRules rules;

    @Transactional
    public PppoeSubscriptionTime addDays(UUID subscriptionId, Integer days, String reason) {
        rules.requireReason(reason);
        int add = days == null ? 0 : days;
        rules.requireMayAdd(add * 1440L);
        PppoeSubscription subscription = require(subscriptionId);

        if (subscription.getPausedAt() != null) {
            int left = subscription.getPausedRemainingDays() == null ? 0 : subscription.getPausedRemainingDays();
            subscription.setPausedRemainingDays(left + add);
            subscriptionRepository.save(subscription);
        } else if (subscription.getStatus() == PppoeSubscriptionStatus.ACTIVE) {
            LocalDate today = BusinessTime.nowEat().toLocalDate();
            LocalDate base = subscription.getExpiryDate().isAfter(today) ? subscription.getExpiryDate() : today;
            subscription.setExpiryDate(base.plusDays(add));
            subscriptionRepository.save(subscription);
            pushExpiryToRadius(subscription);
        } else {
            throw new ApiException("Time can only be added to a subscription that is active or paused. "
                    + "An expired subscription is renewed instead.", HttpStatus.CONFLICT);
        }
        log.info("[SUBSCRIBER-TIME] +{} day(s) on PPPoE subscription {}", add, subscriptionId);
        return toDto(subscription);
    }

    @Transactional
    public PppoeSubscriptionTime pause(UUID subscriptionId, String reason) {
        return pause(subscriptionId, reason, null);
    }

    /** {@code resumeAt}: when the pause ends by itself (null: a person resumes it). */
    @Transactional
    public PppoeSubscriptionTime pause(UUID subscriptionId, String reason, OffsetDateTime resumeAt) {
        rules.requireReason(reason);
        OffsetDateTime resumeBy = rules.requireResumeAt(resumeAt);
        PppoeSubscription subscription = require(subscriptionId);
        if (subscription.getStatus() != PppoeSubscriptionStatus.ACTIVE || subscription.getPausedAt() != null) {
            throw new ApiException("Only an active subscription can be paused.", HttpStatus.CONFLICT);
        }
        long remaining = ChronoUnit.DAYS.between(BusinessTime.nowEat().toLocalDate(), subscription.getExpiryDate());
        if (remaining <= 0) {
            throw new ApiException("This subscription has no days left to pause.", HttpStatus.CONFLICT);
        }
        int used = subscription.getPauseCount() == null ? 0 : subscription.getPauseCount();
        rules.requireMayPause(packageHours(subscription), used);

        subscription.setStatus(PppoeSubscriptionStatus.SUSPENDED);
        subscription.setPausedAt(OffsetDateTime.now());
        subscription.setPausedRemainingDays((int) remaining);
        subscription.setPauseCount(used + 1);
        subscription.setResumeAt(resumeBy);
        subscriptionRepository.save(subscription);
        if (subscription.getAccount() != null) {
            accountService.suspendAccount(subscription.getAccount().getId());
        }
        log.info("[SUBSCRIBER-TIME] paused PPPoE subscription {} with {} day(s) left", subscriptionId, remaining);
        return toDto(subscription);
    }

    @Transactional
    public PppoeSubscriptionTime resume(UUID subscriptionId) {
        return resumeNow(require(subscriptionId));
    }

    /**
     * The scheduled resume: a paused subscription whose resume time has come, resumed with the
     * days it had left. Called by {@link ScheduledResumeJob} under its company; false when it is no
     * longer paused or not due.
     */
    @Transactional
    public boolean resumeIfDue(UUID subscriptionId) {
        return subscriptionRepository.findById(subscriptionId)
                .filter(s -> s.getPausedAt() != null && s.getResumeAt() != null
                        && !s.getResumeAt().isAfter(OffsetDateTime.now()))
                .map(s -> {
                    resumeNow(s);
                    return true;
                })
                .orElse(false);
    }

    private PppoeSubscriptionTime resumeNow(PppoeSubscription subscription) {
        UUID subscriptionId = subscription.getId();
        if (subscription.getPausedAt() == null) {
            throw new ApiException("This subscription is not paused.", HttpStatus.CONFLICT);
        }
        int remaining = subscription.getPausedRemainingDays() == null ? 0 : subscription.getPausedRemainingDays();
        subscription.setExpiryDate(BusinessTime.nowEat().toLocalDate().plusDays(remaining));
        subscription.setStatus(PppoeSubscriptionStatus.ACTIVE);
        subscription.setIsActive(true);
        subscription.setPausedAt(null);
        subscription.setPausedRemainingDays(null);
        subscription.setResumeAt(null);
        subscriptionRepository.save(subscription);
        if (subscription.getAccount() != null) {
            accountService.activateAccount(subscription.getAccount().getId());
        }
        pushExpiryToRadius(subscription);
        log.info("[SUBSCRIBER-TIME] resumed PPPoE subscription {} with {} day(s)", subscriptionId, remaining);
        return toDto(subscription);
    }

    /** Furthest ahead a corrected expiry may be: a guard against a mistyped year. */
    private static final int MAX_CORRECTED_DAYS_AHEAD = 366;

    /**
     * Sets both dates of an active subscription to what they should have been, for mistakes such
     * as a wrong start date or too much time given. Company and system administrators only, with
     * a reason. It can shorten as well as lengthen, and records no payment. An expiry of today or
     * earlier ends the subscription now: the account is suspended and dropped from the router.
     */
    @Transactional
    public PppoeSubscriptionTime correctDates(UUID subscriptionId, LocalDate startDate, LocalDate expiryDate, String reason) {
        if (!TimeAdjustmentRules.isAdministrator()) {
            throw new ApiException("Only a company or system administrator can correct subscription dates.", HttpStatus.FORBIDDEN);
        }
        rules.requireReason(reason);
        if (startDate == null || expiryDate == null) {
            throw new ApiException("Give both the start date and the expiry date.", HttpStatus.BAD_REQUEST);
        }
        LocalDate today = BusinessTime.nowEat().toLocalDate();
        if (startDate.isAfter(today)) {
            throw new ApiException("The start date cannot be in the future.", HttpStatus.BAD_REQUEST);
        }
        if (!expiryDate.isAfter(startDate)) {
            throw new ApiException("The expiry date must be after the start date.", HttpStatus.BAD_REQUEST);
        }
        if (expiryDate.isAfter(today.plusDays(MAX_CORRECTED_DAYS_AHEAD))) {
            throw new ApiException("The expiry date can be at most " + MAX_CORRECTED_DAYS_AHEAD + " days from today.",
                    HttpStatus.BAD_REQUEST);
        }
        PppoeSubscription subscription = require(subscriptionId);
        if (subscription.getPausedAt() != null) {
            throw new ApiException("This subscription is paused: resume it first, then correct its dates.", HttpStatus.CONFLICT);
        }
        if (subscription.getStatus() != PppoeSubscriptionStatus.ACTIVE) {
            throw new ApiException("Only an active subscription can be corrected. An expired one is renewed instead.",
                    HttpStatus.CONFLICT);
        }
        LocalDate fromStart = subscription.getStartDate();
        LocalDate fromExpiry = subscription.getExpiryDate();
        subscription.setStartDate(startDate);
        subscription.setExpiryDate(expiryDate);
        if (expiryDate.isAfter(today)) {
            subscriptionRepository.save(subscription);
            pushExpiryToRadius(subscription);
        } else {
            // ends now, as the expiry job would end it
            subscription.setStatus(PppoeSubscriptionStatus.EXPIRED);
            subscription.setIsActive(false);
            subscriptionRepository.save(subscription);
            PppoeAccount account = subscription.getAccount();
            if (account != null) {
                account.setStatus(com.ikonex.ibs_api.customer.enums.PppoeAccountStatus.SUSPENDED);
                account.setIsActive(false);
                accountRepository.save(account);
                radiusUserService.disableUser(account.getUsername());
                // a router that cannot be reached must not undo the correction: the login is
                // already refused, so the session ends at its next sign-in at the latest
                try {
                    mikrotikService.disconnectUser(account);
                } catch (RuntimeException ex) {
                    log.warn("[SUBSCRIBER-TIME] session of {} not dropped on router {}: {}",
                            account.getUsername(), account.getRouterIp(), ex.getMessage());
                }
            }
        }
        log.info("[SUBSCRIBER-TIME] corrected PPPoE subscription {}: {}..{} -> {}..{}",
                subscriptionId, fromStart, fromExpiry, startDate, expiryDate);
        return toDto(subscription);
    }

    @Transactional(readOnly = true)
    public PppoeSubscriptionTime get(UUID subscriptionId) {
        return toDto(require(subscriptionId));
    }

    private PppoeSubscription require(UUID subscriptionId) {
        PppoeSubscription subscription = subscriptionRepository.findById(subscriptionId)
                .orElseThrow(() -> new ApiException("Subscription not found", HttpStatus.NOT_FOUND));
        String company = scopeGuard.scopeCompany();
        PppoeAccount account = subscription.getAccount();
        if (company != null && (account == null || !company.equalsIgnoreCase(account.getCompanyId()))) {
            // another company's subscription is reported as missing, never confirmed
            throw new ApiException("Subscription not found", HttpStatus.NOT_FOUND);
        }
        return subscription;
    }

    private long packageHours(PppoeSubscription subscription) {
        PppoePackage pkg = subscription.getPackageId() == null ? null
                : packageRepository.findById(subscription.getPackageId()).orElse(null);
        if (pkg != null && pkg.getDurationDays() != null) {
            return pkg.getDurationDays() * 24L;
        }
        if (subscription.getStartDate() != null && subscription.getExpiryDate() != null) {
            return ChronoUnit.DAYS.between(subscription.getStartDate(), subscription.getExpiryDate()) * 24;
        }
        return 0;
    }

    /** Same call the outage compensation screen makes: rate, expiry and limits rewritten together. */
    private void pushExpiryToRadius(PppoeSubscription subscription) {
        PppoeAccount account = subscription.getAccount();
        PppoePackage pkg = subscription.getPackageId() == null ? null
                : packageRepository.findById(subscription.getPackageId()).orElse(null);
        if (account == null || pkg == null) {
            log.warn("[SUBSCRIBER-TIME] subscription {} has no account or package: RADIUS expiry not rewritten",
                    subscription.getId());
            return;
        }
        radiusUserService.updateUserPlan(
                account.getUsername(),
                pkg.getMikrotikRateLimit(),
                subscription.getExpiryDate().atStartOfDay(BusinessTime.EAT_ZONE).toLocalDateTime(),
                null,
                pkg.getIdleTimeoutSeconds(),
                pkg.getDataCapMb() == null ? null : pkg.getDataCapMb().intValue(),
                pkg.getLoginTimeWindow(),
                pkg.getAcctInterimIntervalSeconds());
    }

    private PppoeSubscriptionTime toDto(PppoeSubscription s) {
        return new PppoeSubscriptionTime(
                s.getId(),
                s.getAccount() != null ? s.getAccount().getUsername() : null,
                s.getStatus() != null ? s.getStatus().name() : null,
                s.getPausedAt() != null,
                s.getStartDate(),
                s.getPausedAt() != null ? null : s.getExpiryDate(),
                s.getPausedRemainingDays(),
                s.getPauseCount() == null ? 0 : s.getPauseCount(),
                rules.pausesAllowed(packageHours(s)),
                s.getPausedAt() != null && s.getResumeAt() != null ? s.getResumeAt().toInstant() : null);
    }
}
