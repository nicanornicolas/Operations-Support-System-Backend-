package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.AssignPackageRequest;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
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
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;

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
        PppoePackage pppoePackage = pppoePackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException("Package not found", HttpStatus.NOT_FOUND));

        LocalDate startDate = LocalDate.now();
        LocalDate expiryDate = startDate.plusDays(pppoePackage.getDurationDays());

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
        }

        pppoeSubscriptionRepository.save(subscription);
    }

    @Transactional
    public void renewSubscription(UUID customerId) {
        PppoeSubscription subscription = getActiveSubscription(customerId)
                .orElseThrow(() -> new ApiException("Active subscription not found", HttpStatus.NOT_FOUND));

        PppoePackage pppoePackage = pppoePackageRepository.findById(subscription.getPackageId())
                .orElseThrow(() -> new ApiException("Package not found", HttpStatus.NOT_FOUND));

        LocalDate newExpiryDate = subscription.getExpiryDate().plusDays(pppoePackage.getDurationDays());
        subscription.setExpiryDate(newExpiryDate);

        pppoeSubscriptionRepository.save(subscription);
    }

    public boolean checkExpiry(UUID customerId) {
        return getActiveSubscription(customerId)
                .map(sub -> sub.getExpiryDate().isBefore(LocalDate.now()))
                .orElse(true);
    }
}
