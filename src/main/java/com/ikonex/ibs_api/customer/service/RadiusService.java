package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.RadiusAuthRequest;
import com.ikonex.ibs_api.customer.dto.RadiusAuthResponse;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.enums.RadiusAction;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeRadiusLogRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class RadiusService {
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final PppoeRadiusLogRepository pppoeRadiusLogRepository;
    private final PasswordEncoder passwordEncoder;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private Optional<PppoeSubscription> getActiveSubscription(PppoeAccount account) {
        List<PppoeSubscription> subscriptions = pppoeSubscriptionRepository.findByAccount_IdAndStatus(account.getId(), PppoeSubscriptionStatus.ACTIVE);
        if (subscriptions.isEmpty()) {
            subscriptions = pppoeSubscriptionRepository.findByCustomerIdAndStatus(account.getCustomerId(), PppoeSubscriptionStatus.ACTIVE).stream()
                    .filter(subscription -> subscription.getAccount() == null || subscription.getAccount().getId().equals(account.getId()))
                    .toList();
        }
        if (subscriptions.isEmpty()) {
            return Optional.empty();
        }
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

        String requestRouterIp = request.getRouterIp() != null && !request.getRouterIp().isBlank()
                ? request.getRouterIp()
                : request.getNasIpAddress();
        if (requestRouterIp != null && !requestRouterIp.isBlank()
                && account.getRouterIp() != null && !account.getRouterIp().equals(requestRouterIp)) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Router IP mismatch");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Router IP mismatch")
                    .routerIp(account.getRouterIp())
                    .build();
        }

        if (!passwordEncoder.matches(request.getPassword(), account.getPasswordHash())) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Invalid password");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Invalid password")
                    .build();
        }

        PppoeSubscription subscription = getActiveSubscription(account).orElse(null);

        if (subscription == null) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "No active subscription");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("No active subscription")
                    .build();
        }

        if (!subscription.getExpiryDate().isAfter(LocalDate.now())) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Subscription expired");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Subscription expired")
                    .build();
        }

        PppoePackage pppoePackage = pppoePackageRepository.findById(subscription.getPackageId()).orElse(null);
        int maxDevices = resolveMaxDevices(pppoePackage);

        long activeSessions;
        try {
            String sql = "SELECT COUNT(*) FROM radacct WHERE username = ? AND acctstoptime IS NULL";
            Long count = jdbcTemplate.queryForObject(sql, Long.class, request.getUsername());
            activeSessions = count != null ? count : 0;
        } catch (Exception e) {
            log.error("Unable to check active RADIUS sessions for PPPoE user {}", request.getUsername(), e);
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Unable to check active RADIUS sessions");
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Unable to check active RADIUS sessions")
                    .build();
        }

        if (activeSessions + 1 > maxDevices) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Concurrent device limit exceeded. Max allowed: " + maxDevices);
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Concurrent device limit exceeded")
                    .build();
        }

        String mikrotikRateLimit = pppoePackage != null ? pppoePackage.getMikrotikRateLimit() : null;

        logRadiusEvent(request.getUsername(), RadiusAction.ACCEPT, "Authentication successful");

        return RadiusAuthResponse.builder()
                .result("ACCEPT")
                .mikrotikRateLimit(mikrotikRateLimit)
                .routerIp(account.getRouterIp())
                .build();
    }

    private void logRadiusEvent(String username, RadiusAction action, String reason) {
        com.ikonex.ibs_api.customer.entity.PppoeRadiusLog log = com.ikonex.ibs_api.customer.entity.PppoeRadiusLog.builder()
                .username(username)
                .action(action)
                .reason(reason)
                .isActive(true)
                .build();

        pppoeRadiusLogRepository.save(log);
    }

    private int resolveMaxDevices(PppoePackage pppoePackage) {
        if (pppoePackage == null || pppoePackage.getMaxDevices() == null || pppoePackage.getMaxDevices() < 1) {
            return 1;
        }
        return pppoePackage.getMaxDevices();
    }
}
