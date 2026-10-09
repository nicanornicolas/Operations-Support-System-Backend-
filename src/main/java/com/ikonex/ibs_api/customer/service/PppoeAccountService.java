package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoeAccountRequest;
import com.ikonex.ibs_api.customer.dto.PppoeAccountResponse;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.security.SecureRandom;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PppoeAccountService {
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final CustomerUserRepository customerUserRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final MikrotikService mikrotikService;
    private final RadiusUserService radiusUserService;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final PasswordEncoder passwordEncoder;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAccess companyAccess;
    private static final String PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /**
     * Tenancy R1: a PPPoE account belongs to its customer's company (inherited, never taken
     * from the request), the caller must be allowed to act for that company, and the serving
     * router must belong to the same company.
     */
    private String resolveAccountCompany(CustomerUser customer, RouterMapping routerMapping) {
        if (customer.getCompanyId() == null || customer.getCompanyId().isBlank()) {
            throw new ApiException("This customer is not linked to a company; fix the customer first.",
                    HttpStatus.BAD_REQUEST);
        }
        String companyId = companyAssignment.resolveForNewRecord(customer.getCompanyId());
        if (routerMapping.networkDeviceId() != null) {
            networkDeviceRepository.findById(routerMapping.networkDeviceId()).ifPresent(device -> {
                if (device.getCompanyId() != null && !device.getCompanyId().isBlank()
                        && !companyId.equals(companyAssignment.canonicalCode(device.getCompanyId()))) {
                    throw new ApiException("The selected router belongs to another company.", HttpStatus.BAD_REQUEST);
                }
            });
        }
        return companyId;
    }

    @Transactional
    public PppoeAccountResponse createAccount(PppoeAccountRequest request) {
        CustomerUser customer = validateCustomerKyc(request);
        RouterMapping routerMapping = resolveRouterMapping(request);

        // Validate request.getRouterId()
        if (request.getRouterId() != null) {
            if (request.getNetworkDeviceId() == null) {
                throw new ApiException("Network device ID is required to resolve router: " + request.getRouterId(), HttpStatus.BAD_REQUEST);
            }
            NetworkDevice device = networkDeviceRepository.findById(request.getNetworkDeviceId())
                    .orElseThrow(() -> new ApiException("MikroTik router not found for device ID: " + request.getNetworkDeviceId(), HttpStatus.NOT_FOUND));
            if (!Boolean.TRUE.equals(device.getActive())) {
                throw new ApiException("MikroTik router is inactive", HttpStatus.BAD_REQUEST);
            }
        }

        int maxRetries = 3;
        for (int attempt = 1; attempt <= maxRetries; attempt++) {
            String username = normalizeUsername(request.getUsername(), request.getCustomerId());
            String plainPassword = hasText(request.getPassword()) ? request.getPassword() : generatePassword();

            if (pppoeAccountRepository.findByUsername(username).isPresent()) {
                if (hasText(request.getUsername())) {
                    throw new ApiException("Username already exists", HttpStatus.CONFLICT);
                }
                continue;
            }

            log.info("Creating PPPoE account for customer {} with router {} (attempt {})", request.getCustomerId(), routerMapping.routerIp(), attempt);

            String stationId = request.getStationId() != null ? request.getStationId() : (com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser() != null ? com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser().getStationId() : null);
            String companyId = resolveAccountCompany(customer, routerMapping);

            PppoeAccount account = PppoeAccount.builder()
                    .customerId(request.getCustomerId())
                    .customerIdxno(customer.getIdxno())
                    .username(username)
                    .passwordHash(passwordEncoder.encode(plainPassword))
                    .routerId(request.getRouterId())
                    .networkDeviceId(routerMapping.networkDeviceId())
                    .routerIp(routerMapping.routerIp())
                    .physicalLocation(request.getPhysicalLocation().trim())
                    .routerUsername(request.getRouterUsername())
                    .routerPasswordEncrypted(hasText(request.getRouterPassword()) ? aesEncryptionUtil.encrypt(request.getRouterPassword()) : null)
                    // waits for its first package (SubscriptionService.assignPackage)
                    .status(PppoeAccountStatus.SUSPENDED)
                    .isActive(false)
                    .stationId(parseStationIdToLong(stationId))
                    .companyId(companyId)
                    .build();

            try {
                PppoeAccount savedAccount = pppoeAccountRepository.save(account);
                pppoeAccountRepository.flush();
                radiusUserService.createUser(savedAccount.getUsername(), plainPassword, null, null);
                // no paid period yet: keep the password in RADIUS but refuse the connection
                radiusUserService.disableUser(savedAccount.getUsername());

                PppoeAccountResponse response = toResponse(savedAccount);
                response.setGeneratedPassword(plainPassword);
                return response;
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                if (hasText(request.getUsername()) || attempt == maxRetries) {
                    log.error("Unique constraint violation during PPPoE account creation: {}", e.getMessage());
                    throw new ApiException("Username already exists or conflict occurred during account creation", HttpStatus.CONFLICT);
                }
                log.warn("Concurrency conflict during username generation, retrying... (attempt {})", attempt);
            }
        }
        throw new ApiException("Failed to generate a unique username after " + maxRetries + " attempts", HttpStatus.CONFLICT);
    }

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
        mikrotikService.disconnectUser(account);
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

    private CustomerUser validateCustomerKyc(PppoeAccountRequest request) {
        if (request.getCustomerId() == null) {
            throw new ApiException("Customer is required for PPPoE onboarding", HttpStatus.BAD_REQUEST);
        }
        if (!hasText(request.getPhysicalLocation())) {
            throw new ApiException("Physical location is required for PPPoE KYC", HttpStatus.BAD_REQUEST);
        }

        CustomerUser customer = customerUserRepository.findByUserid(request.getCustomerId().toString())
                .orElseThrow(() -> new ApiException("Customer not found for PPPoE account", HttpStatus.NOT_FOUND));
        if (!hasText(customer.getFirstname()) || !hasText(customer.getPhoneNumber()) || !hasText(customer.getEmail())) {
            throw new ApiException("Customer KYC is incomplete. Name, phone, email and physical location are required", HttpStatus.BAD_REQUEST);
        }
        return customer;
    }

    private RouterMapping resolveRouterMapping(PppoeAccountRequest request) {
        Long networkDeviceId = request.getNetworkDeviceId();
        String routerIp = request.getRouterIp();

        if (networkDeviceId != null) {
            NetworkDevice device = networkDeviceRepository.findById(networkDeviceId)
                    .orElseThrow(() -> new ApiException("MikroTik router not found", HttpStatus.NOT_FOUND));
            if (!"MIKROTIK".equalsIgnoreCase(device.getDeviceType())) {
                throw new ApiException("PPPoE account must be mapped to a MikroTik router", HttpStatus.BAD_REQUEST);
            }
            if (!Boolean.TRUE.equals(device.getActive())) {
                throw new ApiException("MikroTik router is inactive", HttpStatus.BAD_REQUEST);
            }
            routerIp = Optional.ofNullable(device.getVpnIp()).filter(this::hasText).orElse(device.getIpAddress());
        }

        if (!hasText(routerIp)) {
            throw new ApiException("Router IP or networkDeviceId is required for PPPoE account mapping", HttpStatus.BAD_REQUEST);
        }

        return new RouterMapping(networkDeviceId, routerIp.trim());
    }

    private String normalizeUsername(String requestedUsername, UUID customerId) {
        if (hasText(requestedUsername)) {
            return requestedUsername.trim();
        }

        String prefix = "pppoe-" + customerId.toString().substring(0, 8);
        String candidate = prefix;
        int suffix = 1;
        while (pppoeAccountRepository.findByUsername(candidate).isPresent()) {
            candidate = prefix + "-" + suffix++;
        }
        return candidate;
    }

    private String generatePassword() {
        StringBuilder password = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            password.append(PASSWORD_ALPHABET.charAt(SECURE_RANDOM.nextInt(PASSWORD_ALPHABET.length())));
        }
        return password.toString();
    }

    private PppoeAccountResponse toResponse(PppoeAccount account) {
        return PppoeAccountResponse.builder()
                .id(account.getId())
                .customerId(account.getCustomerId())
                .username(account.getUsername())
                .routerId(account.getRouterId())
                .networkDeviceId(account.getNetworkDeviceId())
                .routerIp(account.getRouterIp())
                .physicalLocation(account.getPhysicalLocation())
                .status(account.getStatus())
                .stationId(account.getStationId() == null ? null : account.getStationId().toString())
                .companyId(account.getCompanyId())
                .build();
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private Long parseStationIdToLong(String stationId) {
        if (!hasText(stationId)) {
            return null;
        }
        try {
            return Long.parseLong(stationId.trim());
        } catch (NumberFormatException ex) {
            log.warn("[PPPOE_ACCOUNT] stationId '{}' is not numeric; storing null on PppoeAccount", stationId);
            return null;
        }
    }

    private record RouterMapping(Long networkDeviceId, String routerIp) {
        private RouterMapping {
            Objects.requireNonNull(routerIp, "routerIp");
        }
    }
}
