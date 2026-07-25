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
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.entity.CustomerUser;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SubscriptionService {
    private static final int STANDARD_SESSION_DAYS = 30;

    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final MikrotikService mikrotikService;
    private final CustomerUserRepository customerUserRepository;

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
        Long customerIdxno = customer.getIdxno();

        PppoePackage pppoePackage = pppoePackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException("Package not found", HttpStatus.NOT_FOUND));

        LocalDate startDate = LocalDate.now();
        LocalDate expiryDate = startDate.plusDays(resolveDurationDays(pppoePackage));

        // Mark existing active subscriptions as CANCELLED
        List<PppoeSubscription> activeSubs = pppoeSubscriptionRepository.findByCustomerIdAndStatus(request.getCustomerId(), PppoeSubscriptionStatus.ACTIVE);
        for (PppoeSubscription activeSub : activeSubs) {
            activeSub.setStatus(PppoeSubscriptionStatus.CANCELLED);
            activeSub.setIsActive(false);
            pppoeSubscriptionRepository.save(activeSub);
        }

        // Resolve PppoeAccount
        PppoeAccount account = null;
        if (request.getAccountId() != null) {
            account = pppoeAccountRepository.findById(request.getAccountId())
                    .orElseThrow(() -> new ApiException("PPPoE account not found", HttpStatus.NOT_FOUND));
        } else {
            List<PppoeAccount> accounts = pppoeAccountRepository.findByCustomerId(request.getCustomerId());
            if (!accounts.isEmpty()) {
                account = accounts.get(0);
            }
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
            mikrotikService.updatePackageAndResetSession(account, pppoePackage);
        } else {
            pppoeAccountRepository.findByCustomerId(request.getCustomerId())
                    .forEach(acc -> mikrotikService.updatePackageAndResetSession(acc, pppoePackage));
        }
    }

    @Transactional
    public void renewSubscription(UUID customerId) {
        renewOrReactivateSubscription(customerId);
    }

    @Transactional
    public void renewSubscription(UUID customerId, UUID accountId) {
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

    private void renewOrReactivateSubscriptionInternal(UUID customerId, UUID accountId) {
        validatePppoeCustomer(customerId);

        CustomerUser customer = customerUserRepository.findByUserid(customerId.toString())
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
        Long customerIdxno = customer.getIdxno();

        PppoeSubscription subscription;
        if (accountId != null) {
            subscription = pppoeSubscriptionRepository.findByCustomerId(customerId).stream()
                    .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                    .filter(s -> s.getAccount() != null && s.getAccount().getId().equals(accountId))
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

        LocalDate today = LocalDate.now();
        LocalDate baseDate = subscription.getExpiryDate() != null && subscription.getExpiryDate().isAfter(today)
                ? subscription.getExpiryDate()
                : today;

        subscription.setStartDate(today);
        subscription.setExpiryDate(baseDate.plusDays(resolveDurationDays(pppoePackage)));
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
            boolean wasSuspended = accountToRenew.getStatus() == PppoeAccountStatus.SUSPENDED;
            accountToRenew.setStatus(PppoeAccountStatus.ACTIVE);
            accountToRenew.setIsActive(true);
            accountToRenew.setCustomerIdxno(customerIdxno);
            pppoeAccountRepository.save(accountToRenew);
            if (wasSuspended) {
                mikrotikService.enablePppoeSecret(accountToRenew);
            }
            mikrotikService.updatePackageAndResetSession(accountToRenew, pppoePackage);
        }
    }

    public boolean checkExpiry(UUID customerId) {
        return getActiveSubscription(customerId)
                .map(sub -> sub.getExpiryDate().isBefore(LocalDate.now()))
                .orElse(true);
    }

    public List<PppoeSubscriptionResponse> getSubscriptionsByCustomerId(UUID customerId) {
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

    private int resolveDurationDays(PppoePackage pppoePackage) {
        return pppoePackage.getDurationDays() != null && pppoePackage.getDurationDays() > 0
                ? pppoePackage.getDurationDays()
                : STANDARD_SESSION_DAYS;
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
