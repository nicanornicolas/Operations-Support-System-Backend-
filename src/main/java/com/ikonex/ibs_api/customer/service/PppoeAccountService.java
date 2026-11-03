package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoeAccountResponse;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PppoeAccountService {
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final MikrotikService mikrotikService;
    private final RadiusUserService radiusUserService;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAccess companyAccess;

    public PppoeAccountResponse getAccountById(UUID id) {
        PppoeAccount account = pppoeAccountRepository.findById(id)
                .orElseThrow(() -> new ApiException("Account not found", HttpStatus.NOT_FOUND));
        requireAccountScope(account);
        return toResponse(account);
    }

    public List<PppoeAccountResponse> getAccountsByCustomerId(UUID customerId) {
        return pppoeAccountRepository.findByCustomerId(customerId).stream()
                .filter(account -> companyAccess.allows(account.getCompanyId()))   // own company's accounts only
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public void suspendAccount(UUID id) {
        PppoeAccount account = pppoeAccountRepository.findById(id)
                .orElseThrow(() -> new ApiException("Account not found", HttpStatus.NOT_FOUND));
        requireAccountScope(account);
        account.setStatus(PppoeAccountStatus.SUSPENDED);
        pppoeAccountRepository.save(account);
        radiusUserService.disableUser(account.getUsername());
        // A router that cannot be reached (offline in an outage) must not undo the suspension:
        // the login is already refused, so the session ends at its next sign-in at the latest.
        try {
            mikrotikService.disconnectUser(account);
        } catch (RuntimeException ex) {
            log.warn("PPPoE session of {} not dropped on router {}: {}", account.getUsername(),
                    account.getRouterIp(), ex.getMessage());
        }
        log.info("Suspended PPPoE account {} on router {}", id, account.getRouterIp() != null ? account.getRouterIp() : "unknown");
    }

    @Transactional
    public void activateAccount(UUID id) {
        PppoeAccount account = pppoeAccountRepository.findById(id)
                .orElseThrow(() -> new ApiException("Account not found", HttpStatus.NOT_FOUND));
        requireAccountScope(account);
        // Lifting a suspension gives back a period that is still paid for, nothing more: an
        // account with no package, an expired or a paused one is started by a package, a
        // renewal or a resume.
        boolean hasRunningSubscription = !pppoeSubscriptionRepository
                .findByAccountIdInAndStatusAndExpiryDateGreaterThan(
                        List.of(account.getId()), PppoeSubscriptionStatus.ACTIVE, LocalDate.now(EAT_ZONE))
                .isEmpty();
        if (!hasRunningSubscription) {
            throw new ApiException("This account has no running subscription. Assign a package or renew it instead.",
                    HttpStatus.CONFLICT);
        }
        account.setStatus(PppoeAccountStatus.ACTIVE);
        account.setIsActive(true);
        SubscriptionService.clearDisconnectMarks(account);
        pppoeAccountRepository.save(account);
        radiusUserService.enableUser(account.getUsername());
        log.info("Activated PPPoE account {} on router {}", id, account.getRouterIp() != null ? account.getRouterIp() : "unknown");
    }

    /**
     * Track 2 (L4) — authorize-on-use for PPPoE reads/writes by account id.
     * SYSADMIN/ADMIN/01/02 bypass; roles 03–05 must own the account through the
     * effective company scope (SYSADMIN-selected TenantContext, else JWT claims).
     */
    private void requireAccountScope(PppoeAccount account) {
        if (com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()) {
            return;
        }
        com.ikonex.ibs_api.security.jwt.UserPrincipal user =
                com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (user == null) {
            throw new ApiException("Not authenticated.", HttpStatus.FORBIDDEN);
        }
        String effectiveCompany = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
        if (effectiveCompany == null || effectiveCompany.isBlank()) {
            effectiveCompany = user.getCompanyId();
        }
        if (effectiveCompany == null || !effectiveCompany.equalsIgnoreCase(account.getCompanyId())) {
            log.warn("[SECURITY] Cross-tenant PPPoE access attempt on account {} by user '{}'.",
                    account.getId(), user.getUsername());
            throw new ApiException("Access denied: account is not in your company scope", HttpStatus.FORBIDDEN);
        }
    }

    private PppoeAccountResponse toResponse(PppoeAccount account) {
        return PppoeAccountResponse.builder()
                .id(account.getId())
                .customerId(account.getCustomerId())
                .username(account.getUsername())
                .accountNumber(account.getAccountNumber())
                .routerId(account.getRouterId())
                .networkDeviceId(account.getNetworkDeviceId())
                .routerIp(account.getRouterIp())
                .physicalLocation(account.getPhysicalLocation())
                .status(account.getStatus())
                .stationId(account.getStationId() == null ? null : account.getStationId().toString())
                .companyId(account.getCompanyId())
                .build();
    }
}
