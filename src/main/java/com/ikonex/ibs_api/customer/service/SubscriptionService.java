package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.AssignPackageRequest;
import com.ikonex.ibs_api.customer.dto.PppoeSubscriptionResponse;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.entity.CustomerUser;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionService {
    private static final int STANDARD_SESSION_DAYS = 30;
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final MikrotikService mikrotikService;
    private final RadiusUserService radiusUserService;
    private final CustomerUserRepository customerUserRepository;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAccess companyAccess;

    private Optional<PppoeSubscription> getActiveSubscription(UUID customerId) {
        List<PppoeSubscription> subscriptions = pppoeSubscriptionRepository.findByCustomerIdAndStatus(customerId, PppoeSubscriptionStatus.ACTIVE);
        if (subscriptions.isEmpty()) {
            return Optional.empty();
        }
        // Return the most recent one
        return subscriptions.stream()
                .max((s1, s2) -> s1.getCreatedAt().compareTo(s2.getCreatedAt()));
    }

    @Transactional
    public void assignPackage(AssignPackageRequest request) {
        validatePppoeCustomer(request.getCustomerId());

        CustomerUser customer = customerUserRepository.findByUserid(request.getCustomerId().toString())
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
        companyAccess.requireOrNotFound(customer.getCompanyId(), "Customer not found");
        Long customerIdxno = customer.getIdxno();

        PppoePackage pppoePackage = pppoePackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException("Package not found", HttpStatus.NOT_FOUND));
        // the package must be one of the customer's own company (also enforced by the database)
        if (pppoePackage.getTenantId() != null) {
            companyAccess.requireTenantOrNotFound(pppoePackage.getTenantId(), "Package not found");
        }
        if (Boolean.FALSE.equals(pppoePackage.getIsActive())) {
            throw new ApiException("This package is no longer offered. Choose an active package.", HttpStatus.BAD_REQUEST);
        }

        LocalDate startDate = LocalDate.now();
        LocalDate expiryDate = startDate.plusDays(resolveDurationDays(pppoePackage));

        PppoeAccount account = null;
        if (request.getAccountId() != null) {
            account = pppoeAccountRepository.findById(request.getAccountId())
                    .orElseThrow(() -> new ApiException("PPPoE account not found", HttpStatus.NOT_FOUND));
            if (!account.getCustomerId().equals(request.getCustomerId())) {
                throw new ApiException("PPPoE account does not belong to customer", HttpStatus.BAD_REQUEST);
            }
        } else {
            List<PppoeAccount> accounts = pppoeAccountRepository.findByCustomerId(request.getCustomerId());
            if (!accounts.isEmpty()) {
                account = accounts.get(0);
            }
        }

        List<PppoeSubscription> activeSubs = account != null
                ? pppoeSubscriptionRepository.findByAccount_IdAndStatus(account.getId(), PppoeSubscriptionStatus.ACTIVE)
                : pppoeSubscriptionRepository.findByCustomerIdAndStatus(request.getCustomerId(), PppoeSubscriptionStatus.ACTIVE);
        for (PppoeSubscription activeSub : activeSubs) {
            activeSub.setStatus(PppoeSubscriptionStatus.CANCELLED);
            activeSub.setIsActive(false);
            pppoeSubscriptionRepository.save(activeSub);
        }

        // Create new subscription entry
        PppoeSubscription subscription = PppoeSubscription.builder()
                .customerId(request.getCustomerId())
                .customerIdxno(customerIdxno)
                .account(account)
                .packageId(request.getPackageId())
                .startDate(startDate)
                .expiryDate(expiryDate)
                .status(PppoeSubscriptionStatus.ACTIVE)
                .isActive(true)
                .build();

        pppoeSubscriptionRepository.save(subscription);

        if (account != null) {
            // an account created without a package waits as SUSPENDED: its first package starts it
            account.setStatus(PppoeAccountStatus.ACTIVE);
            account.setIsActive(true);
            clearDisconnectMarks(account);
            pppoeAccountRepository.save(account);
            radiusUserService.enableUser(account.getUsername());
            // Business expiry is EAT midnight, independent of JVM/default/UTC timezone.
            radiusUserService.updateUserPlan(
                    account.getUsername(),
                    pppoePackage.getMikrotikRateLimit(),
                    expiryDate.atStartOfDay(EAT_ZONE).toLocalDateTime(),
                    null,
                    pppoePackage.getIdleTimeoutSeconds(),
                    toIntegerDataCap(pppoePackage.getDataCapMb()),
                    pppoePackage.getLoginTimeWindow(),
                    pppoePackage.getAcctInterimIntervalSeconds());
            resetSessionBestEffort(account);
        } else {
            pppoeAccountRepository.findByCustomerId(request.getCustomerId())
                    .forEach(acc -> {
                        radiusUserService.enableUser(acc.getUsername());
                        // Business expiry is EAT midnight, independent of JVM/default/UTC timezone.
                        radiusUserService.updateUserPlan(
                                acc.getUsername(),
                                pppoePackage.getMikrotikRateLimit(),
                                expiryDate.atStartOfDay(EAT_ZONE).toLocalDateTime(),
                                null,
                                pppoePackage.getIdleTimeoutSeconds(),
                                toIntegerDataCap(pppoePackage.getDataCapMb()),
                                pppoePackage.getLoginTimeWindow(),
                                pppoePackage.getAcctInterimIntervalSeconds());
                        resetSessionBestEffort(acc);
                    });
        }
    }

    @Transactional
    public void renewSubscription(UUID customerId) {
        renewOrReactivateSubscription(customerId);
    }

    @Transactional
    public void renewSubscription(UUID customerId, UUID accountId) {
        requireCustomerInCallerCompany(customerId);
        renewOrReactivateSubscription(customerId, accountId);
    }

    @Transactional
    public void renewOrReactivateSubscription(UUID customerId) {
        renewOrReactivateSubscriptionInternal(customerId, null);
    }

    @Transactional
    public void renewOrReactivateSubscription(UUID customerId, UUID accountId) {
        renewOrReactivateSubscriptionInternal(customerId, accountId);
    }

    @Transactional
    public void renewOrReactivateSubscriptionForPayment(UUID customerId, UUID accountId, UUID subscriptionId) {
        renewOrReactivateSubscriptionForPayment(customerId, accountId, subscriptionId, 1);
    }

    /** A payment of {@code periods} times the package price renews that many periods (at least one). */
    @Transactional
    public void renewOrReactivateSubscriptionForPayment(UUID customerId, UUID accountId, UUID subscriptionId, int periods) {
        renewOrReactivateSubscriptionInternal(customerId, accountId, subscriptionId, Math.max(1, periods));
    }

    private void renewOrReactivateSubscriptionInternal(UUID customerId, UUID accountId) {
        renewOrReactivateSubscriptionInternal(customerId, accountId, null, 1);
    }

    private void renewOrReactivateSubscriptionInternal(UUID customerId, UUID accountId, UUID subscriptionId, int periods) {
        validatePppoeCustomer(customerId);

        CustomerUser customer = customerUserRepository.findByUserid(customerId.toString())
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
        Long customerIdxno = customer.getIdxno();

        PppoeSubscription subscription;
        if (subscriptionId != null) {
            subscription = pppoeSubscriptionRepository.findById(subscriptionId)
                    .filter(s -> s.getCustomerId().equals(customerId))
                    .orElseThrow(() -> new ApiException("Subscription not found for this payment", HttpStatus.NOT_FOUND));
            if (accountId != null && (subscription.getAccount() == null || !subscription.getAccount().getId().equals(accountId))) {
                throw new ApiException("Payment account does not match subscription", HttpStatus.BAD_REQUEST);
            }
        } else if (accountId != null) {
            subscription = pppoeSubscriptionRepository.findByAccount_Id(accountId).stream()
                    .filter(s -> s.getCustomerId().equals(customerId))
                    .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                    .max((s1, s2) -> s1.getCreatedAt().compareTo(s2.getCreatedAt()))
                    .orElseThrow(() -> new ApiException("Subscription not found for this account", HttpStatus.NOT_FOUND));
        } else {
            subscription = pppoeSubscriptionRepository.findByCustomerId(customerId).stream()
                    .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                    .max((s1, s2) -> s1.getCreatedAt().compareTo(s2.getCreatedAt()))
                    .orElseThrow(() -> new ApiException("Subscription not found", HttpStatus.NOT_FOUND));
        }

        PppoePackage pppoePackage = pppoePackageRepository.findById(subscription.getPackageId())
                .orElseThrow(() -> new ApiException("Package not found", HttpStatus.NOT_FOUND));

        LocalDate today = LocalDate.now(EAT_ZONE);
        LocalDate baseDate;
        if (subscription.getPausedAt() != null) {
            // Paid while paused: the days the pause kept come back first, then the paid period.
            // Leaving the pause in place let a later Resume reset the expiry and drop what was paid.
            int kept = subscription.getPausedRemainingDays() == null ? 0 : subscription.getPausedRemainingDays();
            baseDate = today.plusDays(kept);
            subscription.setPausedAt(null);
            subscription.setPausedRemainingDays(null);
        } else {
            baseDate = subscription.getExpiryDate() != null && subscription.getExpiryDate().isAfter(today)
                    ? subscription.getExpiryDate()
                    : today;
        }

        subscription.setStartDate(today);
        subscription.setExpiryDate(baseDate.plusDays((long) resolveDurationDays(pppoePackage) * periods));
        subscription.setStatus(PppoeSubscriptionStatus.ACTIVE);
        subscription.setIsActive(true);
        subscription.setCustomerIdxno(customerIdxno);

        PppoeAccount accountToRenew = null;
        if (accountId != null) {
            accountToRenew = pppoeAccountRepository.findById(accountId)
                    .orElseThrow(() -> new ApiException("Account not found", HttpStatus.NOT_FOUND));
            subscription.setAccount(accountToRenew);
        } else {
            accountToRenew = subscription.getAccount() != null 
                    ? subscription.getAccount()
                    : pppoeAccountRepository.findByCustomerId(customerId).stream()
                        .findFirst().orElse(null);
            if (accountToRenew != null && subscription.getAccount() == null) {
                subscription.setAccount(accountToRenew);
            }
        }

        pppoeSubscriptionRepository.save(subscription);

        if (accountToRenew != null) {
            accountToRenew.setStatus(PppoeAccountStatus.ACTIVE);
            accountToRenew.setIsActive(true);
            clearDisconnectMarks(accountToRenew);
            accountToRenew.setCustomerIdxno(customerIdxno);
            pppoeAccountRepository.save(accountToRenew);
            radiusUserService.enableUser(accountToRenew.getUsername());
            // Business expiry is EAT midnight, independent of JVM/default/UTC timezone.
            radiusUserService.updateUserPlan(
                    accountToRenew.getUsername(),
                    pppoePackage.getMikrotikRateLimit(),
                    subscription.getExpiryDate().atStartOfDay(EAT_ZONE).toLocalDateTime(),
                    null,
                    pppoePackage.getIdleTimeoutSeconds(),
                    toIntegerDataCap(pppoePackage.getDataCapMb()),
                    pppoePackage.getLoginTimeWindow(),
                    pppoePackage.getAcctInterimIntervalSeconds());
            resetSessionBestEffort(accountToRenew);
        }
    }

    /**
     * Drops the customer's live session so the next one starts with the new plan. The plan is
     * already in RADIUS by now, so a router that cannot be reached must not undo the package or
     * the payment: the customer gets the new plan on their next connection instead.
     */
    private void resetSessionBestEffort(PppoeAccount account) {
        try {
            mikrotikService.disconnectUser(account);
        } catch (RuntimeException ex) {
            log.warn("PPPoE session of {} was not reset on router {}; the new plan applies on the next connection: {}",
                    account.getUsername(), account.getRouterIp(), ex.getMessage());
        }
    }

    public boolean checkExpiry(UUID customerId) {
        return getActiveSubscription(customerId)
                .map(sub -> sub.getExpiryDate().isBefore(LocalDate.now()))
                .orElse(true);
    }

    /** Dashboard entry points check the customer's company; payment settlement calls the methods below directly. */
    private void requireCustomerInCallerCompany(UUID customerId) {
        CustomerUser customer = customerUserRepository.findByUserid(String.valueOf(customerId))
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
        companyAccess.requireOrNotFound(customer.getCompanyId(), "Customer not found");
        requireOwnerWhenCustomerRole(customer);
    }

    /** A customer-role caller (05 / CUSTOMER) reaches only their own record; staff are not affected. */
    private void requireOwnerWhenCustomerRole(CustomerUser owner) {
        var caller = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (caller != null && (com.ikonex.ibs_api.security.SecurityUtils.ROLE_CUSTOMER.equals(caller.getRole())
                || "CUSTOMER".equalsIgnoreCase(caller.getRole()))
                && (owner.getUsername() == null || !owner.getUsername().equalsIgnoreCase(caller.getUsername()))) {
            throw new ApiException("Customer not found", HttpStatus.NOT_FOUND);
        }
    }

    public List<PppoeSubscriptionResponse> getSubscriptionsByCustomerId(UUID customerId) {
        requireCustomerInCallerCompany(customerId);
        validatePppoeCustomer(customerId);
        return pppoeSubscriptionRepository.findByCustomerId(customerId).stream()
                .map(this::toResponse)
                .toList();
    }

    private PppoeSubscriptionResponse toResponse(PppoeSubscription subscription) {
        String packageName = pppoePackageRepository.findById(subscription.getPackageId())
                .map(PppoePackage::getName)
                .orElse("Unknown Package");

        return PppoeSubscriptionResponse.builder()
                .id(subscription.getId())
                .customerId(subscription.getCustomerId())
                .accountId(subscription.getAccount() != null ? subscription.getAccount().getId() : null)
                .packageId(subscription.getPackageId())
                .packageName(packageName)
                .startDate(subscription.getStartDate())
                .expiryDate(subscription.getExpiryDate())
                .daysRemaining(ChronoUnit.DAYS.between(LocalDate.now(), subscription.getExpiryDate()))
                .status(subscription.getStatus())
                .isActive(subscription.getIsActive())
                .createdAt(subscription.getCreatedAt())
                .updatedAt(subscription.getUpdatedAt())
                .build();
    }

    /**
     * The expiry jobs mark an account when they cut it off. A running account must not carry the
     * marks of an earlier expiry: the 5-minute job skips an account already marked, so the next
     * expiry went unnoticed until midnight.
     */
    static void clearDisconnectMarks(PppoeAccount account) {
        account.setDisconnectAttemptedAt(null);
        account.setDisconnectConfirmedAt(null);
        account.setDisconnectAttemptCount(0);
    }

    private int resolveDurationDays(PppoePackage pppoePackage) {
        return pppoePackage.getDurationDays() != null && pppoePackage.getDurationDays() > 0
                ? pppoePackage.getDurationDays()
                : STANDARD_SESSION_DAYS;
    }

    private Integer toIntegerDataCap(Long dataCapMb) {
        if (dataCapMb == null) {
            return null;
        }
        if (dataCapMb > Integer.MAX_VALUE) {
            throw new ApiException("Package data cap exceeds supported RADIUS provisioning range", HttpStatus.BAD_REQUEST);
        }
        return dataCapMb.intValue();
    }

    public void validatePppoeCustomer(UUID customerId) {
        if (customerId == null) {
            throw new ApiException("Customer is required", HttpStatus.BAD_REQUEST);
        }
        if (!pppoeAccountRepository.existsByCustomerId(customerId)) {
            throw new ApiException("PPPoE customer not found: " + customerId, HttpStatus.NOT_FOUND);
        }
    }
}
