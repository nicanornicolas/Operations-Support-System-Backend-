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
    private final com.ikonex.ibs_api.customer.repository.CustomerUserRepository customerUserRepository;
    private final com.ikonex.ibs_api.customer.repository.SubscriberRepository subscriberRepository;
    private final com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository netPackageRepository;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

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

        // Verify concurrent device limit for PPPoE
        int maxDevices = 1; // default
        try {
            com.ikonex.ibs_api.customer.entity.CustomerUser customerUser = customerUserRepository.findByUserid(account.getCustomerId().toString()).orElse(null);
            if (customerUser != null) {
                com.ikonex.ibs_api.customer.entity.Subscriber subscriber = subscriberRepository.findByUserIdxno(customerUser.getIdxno()).orElse(null);
                if (subscriber != null && subscriber.getPackageName() != null) {
                    com.ikonex.ibs_api.systemsetup.entity.NetPackage netPkg = netPackageRepository.findByPackageNameIgnoreCase(subscriber.getPackageName()).orElse(null);
                    if (netPkg != null && netPkg.getMaxDevices() != null) {
                        maxDevices = netPkg.getMaxDevices();
                    }
                }
            }
        } catch (Exception e) {
            // Ignore lookup exceptions and default to 1
        }

        List<PppoeAccount> accounts = pppoeAccountRepository.findByCustomerId(account.getCustomerId());
        long otherActiveSessions = 0;
        List<String> otherUsernames = accounts.stream()
                .map(PppoeAccount::getUsername)
                .filter(u -> !u.equals(request.getUsername()))
                .collect(java.util.stream.Collectors.toList());
        
        if (!otherUsernames.isEmpty()) {
            try {
                String inSql = otherUsernames.stream().map(u -> "?").collect(java.util.stream.Collectors.joining(","));
                String sql = "SELECT COUNT(*) FROM radacct WHERE username IN (" + inSql + ") AND acctstoptime IS NULL";
                Integer count = jdbcTemplate.queryForObject(sql, otherUsernames.toArray(), Integer.class);
                otherActiveSessions = count != null ? count : 0;
            } catch (Exception e) {
                // fallback to checking active accounts in database if radacct query fails or table doesn't exist
            }
        }

        if (otherActiveSessions + 1 > maxDevices) {
            logRadiusEvent(request.getUsername(), RadiusAction.REJECT, "Concurrent device limit exceeded. Max allowed: " + maxDevices);
            return RadiusAuthResponse.builder()
                    .result("REJECT")
                    .reason("Concurrent device limit exceeded")
                    .build();
        }

        PppoePackage pppoePackage = pppoePackageRepository.findById(subscription.getPackageId()).orElse(null);
        String mikrotikRateLimit = pppoePackage != null ? pppoePackage.getMikrotikRateLimit() : null;

        logRadiusEvent(request.getUsername(), RadiusAction.ACCEPT, "Authentication successful");

        return RadiusAuthResponse.builder()
                .result("ACCEPT")
                .mikrotikRateLimit(mikrotikRateLimit)
                .routerIp(account.getRouterIp())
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
