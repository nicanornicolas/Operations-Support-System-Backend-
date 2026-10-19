package com.ikonex.ibs_api.domain.reconciliation.service;

import com.ikonex.ibs_api.common.constants.AppConstants;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.customer.dto.CustomerDeviceRequest;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.service.CustomerDeviceService;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.service.EntitlementService;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrder;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrderStatus;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.repository.ServiceOrderRepository;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared TV provisioning implementation (ADR-01, C-24).
 *
 * Called from BOTH purchase paths:
 *   1. Live captive portal: {@code UnifiedPaymentCallbackService.handleHotspotCallback}
 *      (trigger_payments) - guests are auto-provisioned phone-keyed profiles (C-06/C-22/C-27).
 *   2. Reconciliation: {@code PaymentSettledEventListener.processTvProvisioning}
 *      (service_orders) - the customer already exists.
 *
 * Both end in the same outcome: customer_devices MAB row (VLAN30/IGMP radreply),
 * a ServiceEntitlement (device_class='TV') and (for path 1 only) double-entry
 * guarded by the caller's ledger post.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TvProvisioningService {

    private final CustomerRepository customerRepository;
    private final CustomerUserRepository customerUserRepository;
    private final CompanyRepository companyRepository;
    private final NetPackageRepository netPackageRepository;
    private final CustomerDeviceService customerDeviceService;
    private final EntitlementService entitlementService;
    private final ServiceOrderRepository serviceOrderRepository;

    /** Error code (ApiException message) when a phone already belongs to a customer of another company. */
    public static final String PHONE_OTHER_TENANT = "TV_CUSTOMER_PHONE_OTHER_TENANT";

    /**
     * Path 1 - live captive-portal TV purchase without a payment row.
     * Creates a one-off COMPLETED service_orders anchor: service_entitlements.service_order_id
     * is a NOT NULL foreign key to service_orders, so the random UUID this method used
     * to pass failed the constraint on every first-time TV entitlement.
     */
    @Transactional
    public ServiceEntitlement provisionTvForPortal(String phone, String macAddress, Long packageId,
                                                   String companyCode, Long stationId, Long routerId,
                                                   String ipAddress, String deviceName) {
        return provisionTvForPayment(null, phone, macAddress, packageId, companyCode, stationId, routerId,
                "TVP-" + UUID.randomUUID(), null);
    }

    /**
     * Path 1 for a settled trigger_payments row (captive-portal TV purchase).
     * <p>
     * Idempotent per {@code orderNumber}: the payment's COMPLETED service_orders anchor
     * is created once and reused, and the entitlement service treats a replay for the
     * same order as a no-op. Callers must also hold the payment row lock and record
     * provisioned_at in the same transaction, which covers the extend case.
     *
     * @param customerIdxno customer resolved at initiation, or null to resolve by phone
     * @param orderNumber   deterministic per payment, e.g. "TVP-" + payment id (max 50 chars)
     * @param amount        charged amount (service_orders.amount is NOT NULL; falls back to the package price)
     */
    @Transactional
    public ServiceEntitlement provisionTvForPayment(Long customerIdxno, String phone, String macAddress, Long packageId,
                                                    String companyCode, Long stationId, Long routerId,
                                                    String orderNumber, BigDecimal amount) {
        String normalizedMac = normalizeMac(macAddress);
        NetPackage pkg = findPackage(packageId);
        UUID companyUuid = resolveCompanyUuid(companyCode);
        Long ownerIdxno = customerIdxno != null ? customerIdxno
                : ensureCustomer(phone, companyCode, stationId != null ? String.valueOf(stationId) : null);

        BigDecimal orderAmount = amount != null ? amount : (pkg.getPrice() != null ? pkg.getPrice() : BigDecimal.ZERO);
        ServiceOrder anchor = serviceOrderRepository.findByOrderNumber(orderNumber)
                .orElseGet(() -> serviceOrderRepository.save(ServiceOrder.builder()
                        .orderNumber(orderNumber)
                        .customerId(ownerIdxno)
                        .packageId(packageId)
                        .amount(orderAmount.setScale(2, RoundingMode.HALF_UP))
                        .currency("KES")
                        .serviceType(ServiceType.TV)
                        .status(ServiceOrderStatus.COMPLETED)
                        .companyId(companyUuid)
                        .stationId(stationId)
                        .routerId(routerId)
                        .build()));

        provisionMab(deviceOwner(ownerIdxno, phone, companyCode), normalizedMac, null, pkg);
        return entitlementService.createOrExtendTvEntitlement(
                ownerIdxno, companyUuid, stationId, routerId, packageId, normalizedMac, null, anchor.getId());
    }

    /**
     * Customer user that owns {@code phone} and may be used in {@code companyCode}:
     * same company, or a legacy row with no company. Matching ignores stored
     * formatting (see CustomerUserRepository#findByNormalizedPhone); when several
     * rows match, the oldest same-tenant row wins, so the choice is deterministic.
     */
    @Transactional(readOnly = true)
    public Optional<CustomerUser> findTenantCustomerUser(String phone, String companyCode) {
        String msisdn = com.ikonex.ibs_api.common.util.PhoneUtil.normalizeLenient(phone);
        if (msisdn == null || msisdn.isBlank()) {
            return Optional.empty();
        }
        return customerUserRepository.findByNormalizedPhone(msisdn).stream()
                .filter(user -> sameTenant(user.getCompanyId(), companyCode))
                .findFirst();
    }

    /** True when the phone belongs only to customers of other companies. */
    @Transactional(readOnly = true)
    public boolean phoneOwnedByOtherTenant(String phone, String companyCode) {
        String msisdn = com.ikonex.ibs_api.common.util.PhoneUtil.normalizeLenient(phone);
        if (msisdn == null || msisdn.isBlank()) {
            return false;
        }
        java.util.List<CustomerUser> matches = customerUserRepository.findByNormalizedPhone(msisdn);
        return !matches.isEmpty() && matches.stream().noneMatch(user -> sameTenant(user.getCompanyId(), companyCode));
    }

    static boolean sameTenant(String rowCompany, String companyCode) {
        return rowCompany == null || rowCompany.isBlank() || companyCode == null
                || rowCompany.trim().equalsIgnoreCase(companyCode.trim());
    }

    @Transactional
    public Long ensurePortalCustomer(String phone, String companyCode, String stationId) {
        return ensureCustomer(phone, companyCode, stationId);
    }

    /**
     * Path 2 - service_orders / PaymentSettledEvent reconciliation path.
     * The customer and company dimensions are the order's; a service_order row exists.
     */
    @Transactional
    public ServiceEntitlement provisionTvForOrder(Long customerIdxno, UUID companyId, Long stationId,
                                                  Long routerId, Long packageId, String macAddress,
                                                  String ipAddress, String deviceName, UUID serviceOrderId) {
        String normalizedMac = normalizeMac(macAddress);
        NetPackage pkg = findPackage(packageId);

        provisionMab(deviceOwner(customerIdxno, null, null), normalizedMac, deviceName, pkg);
        return entitlementService.createOrExtendTvEntitlement(
                customerIdxno, companyId, stationId, routerId, packageId, normalizedMac, ipAddress, serviceOrderId);
    }

    /**
     * The owner a device row points at. Since V2026100905 customer_devices.customer_idxno
     * references users.idxno (the customer's login row), not customers.idxno, which is what
     * the TV path carries; the two numbers differ. Found through the customer's username,
     * which both rows share, else by phone within the company.
     */
    private Long deviceOwner(Long customerIdxno, String phone, String companyCode) {
        Optional<CustomerUser> user = customerIdxno == null ? Optional.empty()
                : customerRepository.findById(customerIdxno)
                        .flatMap(customer -> customerUserRepository.findByUsername(customer.getUsername()));
        if (user.isEmpty() && phone != null) {
            user = findTenantCustomerUser(phone, companyCode);
        }
        return user.map(CustomerUser::getIdxno).orElseThrow(() -> new ApiException(
                "No customer login (users row) found for TV customer " + customerIdxno, HttpStatus.CONFLICT));
    }

    /**
     * Writes a TV's MAC login again (after a pause), with the package's speed. The device row
     * keeps its owner; it is set back to ACTIVE.
     */
    @Transactional
    public void restoreMacLogin(Long deviceOwnerUserIdxno, String macAddress, Long packageId, String deviceName) {
        provisionMab(deviceOwnerUserIdxno, normalizeMac(macAddress), deviceName, findPackage(packageId));
    }

    private void provisionMab(Long customerIdxno, String normalizedMac, String deviceName, NetPackage pkg) {
        CustomerDeviceRequest request = new CustomerDeviceRequest();
        request.setCustomerIdxno(customerIdxno);
        request.setMacAddress(normalizedMac);
        request.setDeviceName(deviceName != null && !deviceName.isBlank() ? deviceName : "Smart TV");
        customerDeviceService.registerMabDevice(
                request,
                CustomerDeviceService.SERVICE_TYPE_TV,
                resolveRateLimit(pkg),
                pkg.getIdxno());
    }

    /**
     * Mirrors {@code HotspotSessionService.resolveBandwidthProfile} so the TV MAB
     * row and the hotspot session write IDENTICAL Mikrotik-Rate-Limit semantics
     * (upload/download order, K/M suffix from bandwidthType, "default" fallback).
     */
    private String resolveRateLimit(NetPackage pkg) {
        if (pkg.getRateLimit() != null && !pkg.getRateLimit().isBlank()) {
            return pkg.getRateLimit();
        }
        if (pkg.getSpeedUpload() != null && pkg.getSpeedDownload() != null) {
            String unit = pkg.getBandwidthType() != null
                    ? pkg.getBandwidthType().toLowerCase() : "mbps";
            String suffix = unit.contains("k") ? "K" : "M";
            return pkg.getSpeedUpload() + suffix + "/" + pkg.getSpeedDownload() + suffix;
        }
        return "default";
    }

    private NetPackage findPackage(Long packageId) {
        return netPackageRepository.findById(packageId)
                .orElseThrow(() -> new ApiException("TV package not found: " + packageId, HttpStatus.NOT_FOUND));
    }

    private String normalizeMac(String macAddress) {
        if (macAddress == null || macAddress.isBlank()) {
            throw new ApiException("MAC address is required for TV provisioning", HttpStatus.BAD_REQUEST);
        }
        try {
            return MacUtils.normalize(macAddress);
        } catch (IllegalArgumentException ex) {
            throw new ApiException("MAC address must use XX:XX:XX:XX:XX:XX format", HttpStatus.BAD_REQUEST);
        }
    }

    private UUID resolveCompanyUuid(String companyCode) {
        if (companyCode == null || companyCode.isBlank()) {
            throw new ApiException("Company context missing for TV provisioning", HttpStatus.BAD_REQUEST);
        }
        Optional<Company> companyOpt = companyRepository.findByCode(companyCode);
        if (companyOpt.isPresent()) {
            return companyOpt.get().getId();
        }
        return companyRepository.findByAliasIgnoreCase(companyCode)
                .map(Company::getId)
                .orElseThrow(() -> new ApiException("Unknown company code: " + companyCode, HttpStatus.BAD_REQUEST));
    }

    /**
     * Phone-keyed guest provisioning (C-06/C-22). Reuses an existing customer for
     * the phone when present; otherwise auto-creates Customer + CustomerUser with a
     * non-loginable {@code tv_<phone>} identity. Both rows share the username so the
     * legacy PPPoE/MAB mappings (resolvePppoeCustomerIds) keep working.
     */
    private Long ensureCustomer(String phone, String companyCode, String stationId) {
        String normalizedPhone = com.ikonex.ibs_api.common.util.PhoneUtil.normalizeLenient(phone);
        String username = (normalizedPhone == null || normalizedPhone.isBlank())
                ? "tv_" + UUID.randomUUID().toString().substring(0, 8)
                : "tv_" + normalizedPhone.replaceAll("\\D", "");

        Optional<CustomerUser> userOpt = (normalizedPhone == null || normalizedPhone.isBlank())
                ? Optional.empty() : findTenantCustomerUser(normalizedPhone, companyCode);

        if (userOpt.isEmpty() && phoneOwnedByOtherTenant(normalizedPhone, companyCode)) {
            // Only another tenant's customer owns this phone. Never attach this tenant's
            // entitlement to it; fail deterministically (the payment parks for support).
            throw new ApiException(PHONE_OTHER_TENANT, HttpStatus.CONFLICT);
        }
        if (userOpt.isPresent()) {
            CustomerUser existing = userOpt.get();
            Optional<Customer> customerOpt = customerRepository.findByUsername(existing.getUsername());
            if (customerOpt.isPresent()) {
                return customerOpt.get().getIdxno();
            }
            Customer linked = Customer.builder()
                    .customerId(UUID.randomUUID())
                    .username(existing.getUsername())
                    .password(existing.getPassword() != null ? existing.getPassword() : "")
                    .firstname(existing.getFirstname() != null ? existing.getFirstname() : "Guest")
                    .lname("Subscriber")
                    .phoneNumber(existing.getPhoneNumber())
                    .isActive(true)
                    .isSubActive(true)
                    .canLogin(false)
                    .ip("0.0.0.0")
                    .packageName("TV")
                    .custtype("GUEST")
                    .role("CUSTOMER")
                    .companyId(companyCode)
                    .stationId(stationId)
                    .build();
            Customer saved = customerRepository.save(linked);
            log.info("[TV-GUEST] Linked guest Customer {} to existing user {}",
                    saved.getIdxno(), existing.getUsername());
            return saved.getIdxno();
        }

        // Concurrent same-phone purchases race the unique keys below; retry once
        // on constraint violation by reconciling to whatever row won the race so
        // a paid TV purchase is never lost to a swallowed duplicate-key error.
        try {
            CustomerUser user = CustomerUser.builder()
                    .username(username)
                    .userid("U-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase())
                    .password("")
                    .firstname("Guest")
                    .otherName("Subscriber")
                    .phoneNumber(normalizedPhone)
                    .role(AppConstants.CUSTOMER_ROLE_CODE)
                    .isActive(true)
                    .canLogin(false)
                    .stationId(stationId)
                    .companyId(companyCode)
                    .build();
            CustomerUser savedUser = customerUserRepository.save(user);

            Customer customer = Customer.builder()
                    .customerId(UUID.randomUUID())
                    .username(savedUser.getUsername())
                    .password("")
                    .firstname("Guest")
                    .lname("Subscriber")
                    .phoneNumber(savedUser.getPhoneNumber())
                    .isActive(true)
                    .isSubActive(true)
                    .canLogin(false)
                    .ip("0.0.0.0")
                    .packageName("TV")
                    .custtype("GUEST")
                    .role("CUSTOMER")
                    .companyId(companyCode)
                    .stationId(stationId)
                    .build();
            Customer saved = customerRepository.save(customer);
            log.info("[TV-GUEST] Auto-provisioned guest customer {} (user: {}) for phone {}",
                    saved.getIdxno(), savedUser.getUsername(), normalizedPhone);
            return saved.getIdxno();
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            log.warn("[TV-GUEST] Concurrent guest creation for phone {} raced; reconciling to winner: {}",
                    normalizedPhone, ex.getMessage());
            Customer winner = (normalizedPhone == null || normalizedPhone.isBlank())
                    ? customerRepository.findByUsername(username).orElse(null)
                    : customerRepository.findByPhoneNumber(normalizedPhone).orElse(null);
            if (winner != null) {
                return winner.getIdxno();
            }
            throw new ApiException("Could not resolve customer for TV provisioning", HttpStatus.CONFLICT);
        }
    }
}
