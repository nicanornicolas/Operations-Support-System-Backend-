package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.AssignPackageRequest;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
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

        PppoePackage pppoePackage = pppoePackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException("Package not found", HttpStatus.NOT_FOUND));

        LocalDate startDate = LocalDate.now();
        LocalDate expiryDate = startDate.plusDays(resolveDurationDays(pppoePackage));

        // Check for existing active subscription
        Optional<PppoeSubscription> optionalSubscription = getActiveSubscription(request.getCustomerId());

        PppoeSubscription subscription;
        if (optionalSubscription.isEmpty()) {
            // Create new subscription if none active
            subscription = PppoeSubscription.builder()
                    .customerId(request.getCustomerId())
                    .packageId(request.getPackageId())
                    .startDate(startDate)
                    .expiryDate(expiryDate)
                    .status(PppoeSubscriptionStatus.ACTIVE)
                    .isActive(true)
                    .build();
        } else {
            // Update existing active subscription
            subscription = optionalSubscription.get();
            subscription.setPackageId(request.getPackageId());
            subscription.setStartDate(startDate);
            subscription.setExpiryDate(expiryDate);
            subscription.setStatus(PppoeSubscriptionStatus.ACTIVE);
            subscription.setIsActive(true);
        }

        pppoeSubscriptionRepository.save(subscription);
        pppoeAccountRepository.findByCustomerId(request.getCustomerId())
                .forEach(account -> mikrotikService.updatePackageAndResetSession(account, pppoePackage));
    }

    @Transactional
    public void renewSubscription(UUID customerId) {
        renewOrReactivateSubscription(customerId);
    }

    @Transactional
    public void renewOrReactivateSubscription(UUID customerId) {
        validatePppoeCustomer(customerId);

        PppoeSubscription subscription = pppoeSubscriptionRepository.findByCustomerId(customerId).stream()
                .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                .max((s1, s2) -> s1.getCreatedAt().compareTo(s2.getCreatedAt()))
                .orElseThrow(() -> new ApiException("Subscription not found", HttpStatus.NOT_FOUND));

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

        pppoeSubscriptionRepository.save(subscription);
        pppoeAccountRepository.findByCustomerId(customerId).forEach(account -> {
            boolean wasSuspended = account.getStatus() == PppoeAccountStatus.SUSPENDED;
            account.setStatus(PppoeAccountStatus.ACTIVE);
            account.setIsActive(true);
            pppoeAccountRepository.save(account);
            if (wasSuspended) {
                mikrotikService.enablePppoeSecret(account);
            }
            mikrotikService.updatePackageAndResetSession(account, pppoePackage);
        });
    }

    public boolean checkExpiry(UUID customerId) {
        return getActiveSubscription(customerId)
                .map(sub -> sub.getExpiryDate().isBefore(LocalDate.now()))
                .orElse(true);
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
