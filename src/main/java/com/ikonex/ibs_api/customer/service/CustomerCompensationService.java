package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.dto.CompensationDtos;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.entity.SmsMessage;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.repository.SmsMessageRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.settings.repository.SystemSettingRepository;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Outage compensation — atomically extends ACTIVE, future-dated subscriptions
 * on a target NAS (network_device) or station by whole-day credits and re-syncs
 * FreeRADIUS through the proven {@link RadiusUserService} path. It NEVER
 * disconnects a live session, flips status, or touches the billing/GL write
 * surface: once {@code expiry_date} moves into the future the DisconnectScheduler
 * kick band no longer matches the row.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerCompensationService {

    private static final int MAX_EXTENSION_HOURS = 72;

    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final CustomerUserRepository customerUserRepository;
    private final SmsMessageRepository smsMessageRepository;
    private final SystemSettingRepository systemSettingRepository;

    private final ScopedQueryService scopedQueryService;
    private final RadiusUserService radiusUserService;
    private final SmsService smsService;
    private final AuditLogService auditLogService;

    public CompensationDtos.CompensationPreview preview(Long stationId, Long deviceId, Integer extensionHours) {
        validateInput(stationId, deviceId, extensionHours);
        String effectiveCompany = resolveEffectiveCompanyScope();
        String scopeLabel = scopeLabel(deviceId, stationId);
        List<PppoeAccount> accounts = resolveAccounts(deviceId, stationId, effectiveCompany);
        int count = findSubscriptions(accounts).size();
        return new CompensationDtos.CompensationPreview(count, extensionDays(extensionHours), scopeLabel);
    }

    @Transactional
    public CompensationDtos.CompensationResult execute(CompensationDtos.BulkCompensationRequest request) {
        int extensionHours = validateInput(request.stationId(), request.deviceId(), request.extensionHours());
        String effectiveCompany = resolveEffectiveCompanyScope();
        String operator = SecurityUtils.getCurrentUsername();
        String reason = request.reason() == null ? "" : request.reason().trim();

        List<PppoeAccount> accounts = resolveAccounts(request.deviceId(), request.stationId(), effectiveCompany);
        List<PppoeSubscription> subscriptions = findSubscriptions(accounts);

        int extensionDays = extensionDays(extensionHours);
        int notified = 0;

        for (PppoeSubscription subscription : subscriptions) {
            LocalDate newExpiry = subscription.getExpiryDate().plusDays(extensionDays);
            subscription.setExpiryDate(newExpiry);
            pppoeSubscriptionRepository.save(subscription);
            syncRadius(subscription, newExpiry);
        }

        boolean notifyBySms = effectiveNotify(request.notifyBySms());
        if (notifyBySms) {
            notified = sendCompensationSms(subscriptions, extensionDays, effectiveCompany);
        }

        auditLogService.log(operator, AuditModules.CUSTOMER, "OUTAGE_COMPENSATION", AuditModules.Action.POST,
                "Extended " + subscriptions.size() + " active subscription(s) by " + extensionDays
                        + " day(s) on " + scopeLabel(request.deviceId(), request.stationId()) + (reason.isEmpty() ? "" : " — " + reason),
                "/api/v1/customers/bulk/compensate", true);
        log.info("[COMPENSATION] operator={} extended {} subscriptions by {} day(s) on {}",
                operator, subscriptions.size(), extensionDays, scopeLabel(request.deviceId(), request.stationId()));

        return new CompensationDtos.CompensationResult(subscriptions.size(), extensionDays, notified);
    }

    // ----------------------------------------------------------------

    private void syncRadius(PppoeSubscription subscription, LocalDate newExpiry) {
        PppoeAccount account = subscription.getAccount();
        if (account == null || account.getNetworkDeviceId() == null) {
            return;
        }
        PppoePackage pkg = subscription.getPackageId() == null ? null
                : pppoePackageRepository.findById(subscription.getPackageId()).orElse(null);
        if (pkg == null) {
            log.warn("[COMPENSATION] no package for subscription {} — RADIUS expiry not re-pushed", subscription.getId());
            return;
        }
        try {
            radiusUserService.updateUserPlan(
                    account.getUsername(),
                    pkg.getMikrotikRateLimit(),
                    newExpiry.atStartOfDay(BusinessTime.EAT_ZONE).toLocalDateTime(),
                    null,
                    pkg.getIdleTimeoutSeconds(),
                    pkg.getDataCapMb() == null ? null : pkg.getDataCapMb().intValue(),
                    pkg.getLoginTimeWindow(),
                    pkg.getAcctInterimIntervalSeconds());
        } catch (Exception e) {
            log.error("[COMPENSATION] RADIUS re-sync failed for {} — DB date already extended: {}",
                    account.getUsername(), e.getMessage());
        }
    }

    @Transactional
    protected int sendCompensationSms(List<PppoeSubscription> subscriptions, int extensionDays, String companyScope) {
        int notified = 0;
        String dayWord = extensionDays == 1 ? "day" : "days";
        for (PppoeSubscription subscription : subscriptions) {
            Long idxno = subscription.getCustomerIdxno();
            if (idxno == null) {
                continue;
            }
            String phone = null;
            String companyId = companyScope;
            try {
                phone = customerUserRepository.findById(idxno)
                        .map(u -> u.getPhoneNumber())
                        .orElse(null);
                if (subscription.getAccount() != null && subscription.getAccount().getCompanyId() != null) {
                    companyId = subscription.getAccount().getCompanyId();
                }
            } catch (Exception e) {
                log.warn("[COMPENSATION] phone resolution failed for {}: {}", idxno, e.getMessage());
            }
            if (phone == null || phone.isBlank()) {
                continue;
            }
            String message = "Dear Customer, we experienced a service outage. "
                    + "Your account has been credited with " + extensionDays + " bonus " + dayWord + ".";
            try {
                smsMessageRepository.save(SmsMessage.builder()
                        .customerIdxno(idxno)
                        .phoneNumber(phone)
                        .templateCode("OUTAGE_COMPENSATION")
                        .content(message)
                        .companyId(companyId)
                        .build());
                smsService.sendPppoeNotification(phone, "OUTAGE_COMPENSATION", message);
                notified++;
            } catch (Exception e) {
                log.warn("[COMPENSATION] SMS output failed for {}: {}", idxno, e.getMessage());
            }
        }
        return notified;
    }

    private boolean effectiveNotify(Boolean requested) {
        if (requested != null) {
            return requested;
        }
        try {
            return systemSettingRepository.findById("outage.compensation.notify-by-default")
                    .map(s -> "true".equalsIgnoreCase(s.getValue()))
                    .orElse(true);
        } catch (Exception e) {
            return true;
        }
    }

    private List<PppoeAccount> resolveAccounts(Long deviceId, Long stationId, String effectiveCompany) {
        List<PppoeAccount> accounts = deviceId != null
                ? pppoeAccountRepository.findByNetworkDeviceIdAndCompanyId(deviceId, effectiveCompany)
                : pppoeAccountRepository.findByStationIdAndCompanyId(stationId, effectiveCompany);
        for (PppoeAccount account : accounts) {
            if (account.getCompanyId() == null || !account.getCompanyId().equalsIgnoreCase(effectiveCompany)) {
                throw new ApiException("Access denied: target is outside your company scope", org.springframework.http.HttpStatus.FORBIDDEN);
            }
        }
        return accounts;
    }

    private List<PppoeSubscription> findSubscriptions(List<PppoeAccount> accounts) {
        if (accounts.isEmpty()) {
            return List.of();
        }
        List<UUID> accountIds = accounts.stream().map(PppoeAccount::getId).toList();
        return pppoeSubscriptionRepository.findByAccountIdInAndStatusAndExpiryDateGreaterThan(
                accountIds, PppoeSubscriptionStatus.ACTIVE, BusinessTime.nowEat().toLocalDate());
    }

    private String resolveEffectiveCompanyScope() {
        try {
            return scopedQueryService.resolveEffectiveCompanyScope(null);
        } catch (AuthorizationDeniedException e) {
            throw new ApiException("No company scope available", org.springframework.http.HttpStatus.FORBIDDEN);
        }
    }

    private int validateInput(Long stationId, Long deviceId, Integer extensionHours) {
        if ((stationId == null) == (deviceId == null)) {
            throw new ApiException("Provide exactly one of stationId or deviceId", org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        if (extensionHours == null || extensionHours < 1 || extensionHours > MAX_EXTENSION_HOURS) {
            throw new ApiException("extensionHours must be between 1 and 72", org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        return extensionHours;
    }

    private int extensionDays(Integer extensionHours) {
        return Math.max(1, (int) Math.ceil(extensionHours / 24.0));
    }

    private String scopeLabel(Long deviceId, Long stationId) {
        return deviceId != null ? "device " + deviceId : "station " + stationId;
    }
}