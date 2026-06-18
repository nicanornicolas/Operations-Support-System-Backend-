package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.RadiusAuthRequest;
import com.ikonex.ibs_api.customer.dto.RadiusAuthResponse;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeRadiusLog;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.enums.RadiusAction;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeRadiusLogRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RadiusService {
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final PppoeRadiusLogRepository pppoeRadiusLogRepository;
    private final PasswordEncoder passwordEncoder;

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
    public RadiusAuthResponse authenticate(RadiusAuthRequest request) {
        PppoeAccount account = pppoeAccountRepository.findByUsername(request.getUsername()).orElse(null);

        if (account == null) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Account not found");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Account not found")
                    .build();
        }

        if (account.getStatus() != PppoeAccountStatus.ACTIVE) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Account is not active");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Account is not active")
                    .build();
        }

        if (!passwordEncoder.matches(request.getPassword(), account.getPasswordHash())) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Invalid password");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Invalid password")
                    .build();
        }

        PppoeSubscription subscription = getActiveSubscription(account.getCustomerId()).orElse(null);

        if (subscription == null) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "No active subscription");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("No active subscription")
                    .build();
        }

        if (subscription.getExpiryDate().isBefore(LocalDate.now())) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Subscription expired");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Subscription expired")
                    .build();
        }

        PppoePackage pppoePackage = pppoePackageRepository.findById(subscription.getPackageId()).orElse(null);
        String mikrotikRateLimit = pppoePackage != null ? pppoePackage.getMikrotikRateLimit() : null;

        logRadiusEvent(request.getUsername(), RadiusAction.ACCEPT, "Authentication successful");

        return RadiusAuthResponse.builder()
                .result("ACCEPT")
                .mikrotikRateLimit(mikrotikRateLimit)
                .build();
    }

    private void logRadiusEvent(String username, RadiusAction action, String reason) {
        PppoeRadiusLog log = PppoeRadiusLog.builder()
                .username(username)
                .action(action)
                .reason(reason)
                .isActive(true)
                .build();

        pppoeRadiusLogRepository.save(log);
    }
}
