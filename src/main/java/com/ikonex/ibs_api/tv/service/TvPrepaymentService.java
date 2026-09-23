package com.ikonex.ibs_api.tv.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerDevice;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerDeviceRepository;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.tv.dto.TvDeviceVerifyRequest;
import com.ikonex.ibs_api.tv.dto.TvDeviceVerifyResponse;
import com.ikonex.ibs_api.tv.dto.TvPackageOption;
import com.ikonex.ibs_api.tv.dto.TvPaymentInitiateRequest;
import com.ikonex.ibs_api.tv.dto.TvPaymentInitiateResponse;
import com.ikonex.ibs_api.tv.dto.TvPaymentStatusResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TvPrepaymentService {

    private final CustomerUserRepository customerUserRepository;
    private final CustomerRepository customerRepository;
    private final CustomerDeviceRepository customerDeviceRepository;
    private final NetPackageRepository netPackageRepository;
    private final TriggerPaymentRepository triggerPaymentRepository;
    private final ServiceEntitlementRepository entitlementRepository;
    private final TvProvisioningService tvProvisioningService;
    private final MpesaService mpesaService;
    private final JdbcTemplate jdbcTemplate;

    @Transactional(readOnly = true)
    public TvDeviceVerifyResponse verify(TvDeviceVerifyRequest request) {
        String phone = normalizePhone(request.getCustomerPhone());
        String mac = normalizeMac(request.getMacAddress());
        List<String> warnings = new ArrayList<>();
        Optional<CustomerUser> existingUser = customerUserRepository.findByPhoneNumber(phone);
        Optional<CustomerDevice> existingDevice = customerDeviceRepository.findByMacAddress(mac);
        boolean seenInRadacct = seenInRecentRadacct(mac);
        if (existingDevice.isEmpty() && !seenInRadacct) {
            warnings.add("DEVICE_NOT_YET_SEEN_ON_NETWORK");
        }
        if (request.getSelectedPackageId() != null) {
            NetPackage selected = findTvPackage(request.getSelectedPackageId());
            if (selected.getPrice() == null || selected.getPrice().signum() <= 0) {
                warnings.add("PACKAGE_PRICE_MISSING");
            }
        }
        return TvDeviceVerifyResponse.builder()
                .eligible(true)
                .existingCustomer(existingUser.map(this::existingCustomer).orElse(null))
                .nearestStationId(existingUser.map(CustomerUser::getStationId).filter(this::numeric).map(Long::valueOf).orElse(null))
                .recommendedPackages(eligiblePackages(null, existingUser.map(CustomerUser::getStationId).orElse(null), mac))
                .softWarnings(warnings)
                .build();
    }

    @Transactional(readOnly = true)
    public List<TvPackageOption> eligiblePackages(String companyCode, String stationId, String macAddress) {
        String normalizedMac = macAddress == null || macAddress.isBlank() ? null : normalizeMac(macAddress);
        boolean knownTvDevice = normalizedMac != null && customerDeviceRepository.findByMacAddress(normalizedMac)
                .map(device -> "TV".equalsIgnoreCase(device.getServiceType()))
                .orElse(false);
        return netPackageRepository.findByPackageCategoryAndActiveStatusTrue("TV").stream()
                .map(pkg -> toOption(pkg, knownTvDevice))
                .toList();
    }

    @Transactional
    public TvPaymentInitiateResponse initiate(TvPaymentInitiateRequest request, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException("Idempotency-Key header is required", HttpStatus.BAD_REQUEST);
        }
        String phone = normalizePhone(request.getPhone());
        String mac = normalizeMac(request.getMacAddress());
        NetPackage pkg = findTvPackage(request.getPackageId());
        BigDecimal serverAmount = scale(pkg.getPrice());
        if (request.getSubmittedAmount() == null || serverAmount.compareTo(scale(request.getSubmittedAmount())) != 0) {
            throw new ApiException("AMOUNT_MISMATCH serverAmount=" + serverAmount, HttpStatus.CONFLICT);
        }
        Long customerIdxno = request.getCustomerId();
        if (customerIdxno == null) {
            customerIdxno = tvProvisioningService.ensurePortalCustomer(phone, companyCode(), null);
        }
        String txRef = "TV-" + BusinessTime.nowEat().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        TriggerPayment payment = TriggerPayment.builder()
                .packageId(pkg.getIdxno().intValue())
                .datecreated(BusinessTime.nowEat())
                .paymentmode("mpesa")
                .customerNumber(phone)
                .issuccessfull(false)
                .status("PENDING_USER_PIN")
                .amount(serverAmount)
                .companyId(companyCode())
                .stationId(null)
                .transactionReference(txRef)
                .macAddress(mac)
                .idempotencyKey(idempotencyKey)
                .build();
        payment = triggerPaymentRepository.save(payment);

        StkPushResponseDto stk = mpesaService.initiateStkPush(
                phone,
                serverAmount.toBigInteger().toString(),
                txRef,
                "TV Package " + pkg.getPackageName(),
                companyCode());
        if (stk == null || stk.getCheckoutRequestID() == null || stk.getCheckoutRequestID().isBlank()) {
            payment.setStatus("INITIATION_FAILED");
            triggerPaymentRepository.save(payment);
            throw new ApiException("M-Pesa did not accept the STK push", HttpStatus.BAD_GATEWAY);
        }
        payment.setCheckoutRequestId(stk.getCheckoutRequestID());
        payment.setMerchantRequestId(stk.getMerchantRequestID());
        triggerPaymentRepository.save(payment);

        return TvPaymentInitiateResponse.builder()
                .transactionReference(txRef)
                .mpesaStkPushTriggered(true)
                .checkoutRequestId(stk.getCheckoutRequestID())
                .statusUrl("/api/v1/tv/payments/" + txRef + "/status")
                .validationOutcome(TvPaymentInitiateResponse.ValidationOutcome.builder()
                        .valid(true)
                        .serverAmount(serverAmount)
                        .message("TV prepayment accepted")
                        .build())
                .build();
    }

    @Transactional(readOnly = true)
    public TvPaymentStatusResponse status(String transactionRef) {
        TriggerPayment payment = triggerPaymentRepository.findByTransactionReference(transactionRef)
                .orElseThrow(() -> new ApiException("TV transaction not found", HttpStatus.NOT_FOUND));
        var entitlement = payment.getMacAddress() == null ? Optional.<com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement>empty()
                : entitlementRepository.findByMacAddressAndServiceTypeAndStatus(payment.getMacAddress(), ServiceType.TV, EntitlementStatus.ACTIVE)
                .or(() -> entitlementRepository.findByMacAddressAndServiceTypeAndStatus(payment.getMacAddress(), ServiceType.TV, EntitlementStatus.AUTHORIZED));
        return TvPaymentStatusResponse.builder()
                .transactionReference(transactionRef)
                .state(state(payment.getStatus(), payment.getIssuccessfull()))
                .settledAt(Boolean.TRUE.equals(payment.getIssuccessfull()) ? payment.getUpdatedAt() : null)
                .failedReason(failedReason(payment.getStatus()))
                .provisionedAt(entitlement.map(com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement::getCreatedAt).orElse(null))
                .provisioningAttempts(entitlement.isPresent() ? 1 : 0)
                .tvEntitlementExpiresAt(entitlement.map(com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement::getExpiresAt).orElse(null))
                .build();
    }

    private NetPackage findTvPackage(Long packageId) {
        NetPackage pkg = netPackageRepository.findById(packageId)
                .orElseThrow(() -> new ApiException("TV package not found", HttpStatus.UNPROCESSABLE_ENTITY));
        if (!"TV".equalsIgnoreCase(pkg.getPackageCategory()) && !"TV".equalsIgnoreCase(pkg.getServiceType())) {
            throw new ApiException("Package is not a TV package", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        return pkg;
    }

    private TvPackageOption toOption(NetPackage pkg, boolean knownTvDevice) {
        return TvPackageOption.builder()
                .packageId(pkg.getIdxno())
                .name(pkg.getPackageName())
                .validityLabel(validityLabel(pkg))
                .speedLabel(speedLabel(pkg))
                .price(scale(pkg.getPrice()))
                .availableForDevice(true)
                .notes(knownTvDevice ? "Known TV device" : null)
                .build();
    }

    private TvDeviceVerifyResponse.ExistingCustomer existingCustomer(CustomerUser user) {
        Optional<Customer> customer = customerRepository.findByUsername(user.getUsername());
        return TvDeviceVerifyResponse.ExistingCustomer.builder()
                .id(customer.map(Customer::getIdxno).orElse(user.getIdxno()))
                .name(user.getFullName() != null ? user.getFullName() : user.getUsername())
                .pendingTvCredits(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                .build();
    }

    private boolean seenInRecentRadacct(String mac) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM radacct
                WHERE callingstationid IS NOT NULL
                  AND UPPER(REPLACE(REPLACE(REPLACE(callingstationid, ':', ''), '-', ''), '.', '')) = ?
                  AND acctstarttime >= CURRENT_TIMESTAMP - INTERVAL '14 days'
                """, Long.class, mac.replace(":", ""));
        return count != null && count > 0;
    }

    private String state(String status, Boolean success) {
        if (Boolean.TRUE.equals(success) || "COMPLETED".equalsIgnoreCase(status)) {
            return "SETTLED";
        }
        if (status != null && status.startsWith("FAILED")) {
            return "FAILED";
        }
        if ("INITIATION_FAILED".equalsIgnoreCase(status)) {
            return "FAILED";
        }
        return "PENDING";
    }

    private String failedReason(String status) {
        return status != null && (status.startsWith("FAILED") || "INITIATION_FAILED".equals(status)) ? status : null;
    }

    private String normalizePhone(String phone) {
        String normalized = PhoneUtil.normalizePhone(phone);
        if (normalized == null || !normalized.matches("254\\d{9}")) {
            throw new ApiException("Invalid phone format", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        return normalized;
    }

    private String normalizeMac(String mac) {
        try {
            return MacUtils.normalize(mac);
        } catch (IllegalArgumentException ex) {
            throw new ApiException("Invalid MAC address", HttpStatus.UNPROCESSABLE_ENTITY);
        }
    }

    private String companyCode() {
        String code = TenantContext.getCompanyCode();
        return code == null || code.isBlank() ? "IBS" : code;
    }

    private String validityLabel(NetPackage pkg) {
        if (pkg.getValidityValue() == null || pkg.getValidityType() == null) {
            return "";
        }
        return pkg.getValidityValue() + " " + pkg.getValidityType().toLowerCase(Locale.ROOT);
    }

    private String speedLabel(NetPackage pkg) {
        if (pkg.getSpeedDownload() == null) {
            return "";
        }
        return pkg.getSpeedDownload() + " Mbps";
    }

    private BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private boolean numeric(String value) {
        return value != null && value.matches("\\d+");
    }
}
