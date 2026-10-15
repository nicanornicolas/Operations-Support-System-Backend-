package com.ikonex.ibs_api.finance.payment.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.RadiusUserService;
import com.ikonex.ibs_api.customer.service.SubscriptionService;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.finance.invoice.entity.Invoice;
import com.ikonex.ibs_api.finance.invoice.repository.InvoiceRepository;
import com.ikonex.ibs_api.finance.payment.dto.ManualPaymentRequest;
import com.ikonex.ibs_api.finance.payment.dto.ManualPaymentResponse;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ManualPaymentService {
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;

    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");
    private static final Set<String> ALLOWED_CHANNELS = Set.of("CASH", "BANK_TRANSFER");
    private static final DateTimeFormatter RECEIPT_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** Optional so the unit tests that build this service by hand need not supply it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.domain.platformfee.FeeSuspensionGuard feeSuspensionGuard;

    private final CustomerUserRepository customerUserRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final InvoiceRepository invoiceRepository;
    private final AccountingService accountingService;
    private final SubscriptionService subscriptionService;
    private final RadiusUserService radiusUserService;

    @Transactional
    public ManualPaymentResponse recordManualPayment(ManualPaymentRequest request, String operatorUsername) {
        String channel = normalizeChannel(request.getChannel());
        BigDecimal amount = validateAmount(request.getAmount());

        CustomerUser customer = customerUserRepository.findById(request.getCustomerIdxno())
                .orElseThrow(() -> new ApiException(
                        "Customer not found: " + request.getCustomerIdxno(), HttpStatus.NOT_FOUND));

        PppoeAccount account = resolveAccount(request, customer);
        String targetCompany = resolveTargetCompany(account, customer);
        enforceScope(targetCompany);
        // a cash or bank payment renews service just as an M-Pesa one does: same cut-off
        if (feeSuspensionGuard != null) {
            feeSuspensionGuard.requireStaffSaleAllowed(account != null ? account.getNetworkDeviceId() : null, targetCompany);
        }

        PppoeSubscription subscription = resolveSubscription(request, account, customer);
        LocalDate expiry = null;
        if (subscription != null) {
            PppoePackage pkg = pppoePackageRepository.findById(subscription.getPackageId()).orElse(null);
            if (pkg != null) {
                expiry = renewAndProvision(account, subscription, pkg);
            }
        }

        String referenceNumber = generateReceiptNumber();
        UUID customerId = resolveCustomerUuid(account, customer);

        PppoePayment payment = PppoePayment.builder()
                .customerId(customerId)
                .customerIdxno(customer.getIdxno())
                .account(account)
                .subscription(subscription)
                .phoneNumber(customer.getPhoneNumber())
                .mpesaReceipt(referenceNumber)
                .amount(amount)
                .status(PppoePaymentStatus.COMPLETED)
                .isActive(true)
                .build();
        PppoePayment saved = pppoePaymentRepository.save(payment);

        FinancialDimensions dimensions = buildDimensions(account, customer, subscription, saved.getId());
        accountingService.postManualPayment(
                saved.getId(),
                "MANUAL_" + channel,
                amount,
                dimensions,
                channel.equals("BANK_TRANSFER") ? "1120" : "1130",
                "4200");

        if (request.getInvoiceId() != null) {
            settleInvoice(request.getInvoiceId(), targetCompany, referenceNumber);
        }

        eventPublisher.publishEvent(new com.ikonex.ibs_api.paymentintegration.event.PaymentConfirmedEvent(
                customer.getPhoneNumber(), targetCompany, amount, referenceNumber, "MANUAL", customer.getIdxno()));
        log.info("[MANUAL-PAYMENT] Recorded {} payment {} for customer idxno {} amounting {}",
                channel, referenceNumber, customer.getIdxno(), amount);

        return ManualPaymentResponse.builder()
                .paymentId(saved.getId())
                .referenceNumber(referenceNumber)
                .amount(amount)
                .channel(channel)
                .expiresAt(expiry != null ? expiry.atStartOfDay(EAT_ZONE).toLocalDateTime() : null)
                .recordedAt(BusinessTime.nowEat())
                .build();
    }

    // ── Validation / resolution ───────────────────────────────────────────

    private String normalizeChannel(String channel) {
        if (channel == null || channel.isBlank()) {
            throw new ApiException("Payment channel is required (CASH or BANK_TRANSFER)", HttpStatus.BAD_REQUEST);
        }
        String normalized = channel.trim().toUpperCase();
        if (!ALLOWED_CHANNELS.contains(normalized)) {
            throw new ApiException("Payment channel must be CASH or BANK_TRANSFER", HttpStatus.BAD_REQUEST);
        }
        return normalized;
    }

    private BigDecimal validateAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new ApiException("Payment amount must be positive", HttpStatus.BAD_REQUEST);
        }
        if (amount.scale() > 2) {
            throw new ApiException("Payment amount must have at most 2 decimal places", HttpStatus.BAD_REQUEST);
        }
        return amount;
    }

    private PppoeAccount resolveAccount(ManualPaymentRequest request, CustomerUser customer) {
        List<PppoeAccount> accounts = pppoeAccountRepository.findByCustomerIdxno(customer.getIdxno());
        if (request.getAccountId() != null) {
            return accounts.stream()
                    .filter(a -> a.getId().equals(request.getAccountId()))
                    .findFirst()
                    .orElseThrow(() -> new ApiException(
                            "PPPoE account does not belong to customer " + customer.getIdxno(),
                            HttpStatus.BAD_REQUEST));
        }
        if (accounts.isEmpty()) {
            throw new ApiException("Not a PPPoE customer", HttpStatus.BAD_REQUEST);
        }
        return accounts.get(0);
    }

    private String resolveTargetCompany(PppoeAccount account, CustomerUser customer) {
        String company = account.getCompanyId();
        if (company == null || company.isBlank()) {
            company = customer.getCompanyId();
        }
        if (company == null || company.isBlank()) {
            throw new ApiException("No company scope", HttpStatus.BAD_REQUEST);
        }
        return company.trim();
    }

    /**
     * Track 2 (L2) scope guard: the effective company is the SYSADMIN tenant
     * context, else the principal's JWT company, else the customer's own. A
     * mismatch against the target company fails closed with 403. SYSADMIN/ADMIN/
     * 01/02 follow {@link SecurityUtils#isSystemOrAdmin()} semantics — the
     * bypass only tolerates the principal's own claims, never an explicit
     * cross-company write from the request body.
     */
    private void enforceScope(String targetCompany) {
        String contextCompany = TenantContext.getCompanyCode();

        UserPrincipal principal = SecurityUtils.getCurrentUser();
        String principalCompany = principal != null
                ? (principal.getCompanyId() != null ? principal.getCompanyId() : principal.getCompanyScope())
                : null;

        String effective;
        if (contextCompany != null && !contextCompany.isBlank()) {
            effective = contextCompany;
        } else if (principalCompany != null && !principalCompany.isBlank()) {
            effective = principalCompany;
        } else {
            effective = targetCompany;
        }

        if (effective == null || effective.isBlank()) {
            throw new ApiException("No company scope", HttpStatus.BAD_REQUEST);
        }
        if (!effective.equals(targetCompany)) {
            log.warn("[ManualPayment] Company scope mismatch — principal '{}' recorded payment for '{}'",
                    effective, targetCompany);
            throw new ApiException("Not in your company scope", HttpStatus.FORBIDDEN);
        }
    }

    private PppoeSubscription resolveSubscription(ManualPaymentRequest request, PppoeAccount account, CustomerUser customer) {
        if (request.getSubscriptionId() != null) {
            return pppoeSubscriptionRepository.findById(request.getSubscriptionId())
                    .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                    .orElse(null);
        }
        List<PppoeSubscription> candidates = account.getCustomerId() != null
                ? pppoeSubscriptionRepository.findByCustomerIdAndStatus(account.getCustomerId(), PppoeSubscriptionStatus.ACTIVE)
                : pppoeSubscriptionRepository.findByCustomerIdxno(customer.getIdxno()).stream()
                        .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                        .toList();
        return candidates.stream()
                .max((s1, s2) -> s1.getCreatedAt().compareTo(s2.getCreatedAt()))
                .orElse(null);
    }

    /**
     * Renews the subscription (extending expiry by the package duration) and
     * provisions the account's FreeRADIUS plan — the exact 8-arg contract used
     * by {@link SubscriptionService}. Returns the post-renewal expiry date.
     */
    private LocalDate renewAndProvision(PppoeAccount account, PppoeSubscription subscription, PppoePackage pkg) {
        if (account.getCustomerId() != null) {
            subscriptionService.renewOrReactivateSubscriptionForPayment(
                    account.getCustomerId(), account.getId(), subscription.getId());
        }
        PppoeSubscription current = pppoeSubscriptionRepository.findById(subscription.getId())
                .filter(s -> s.getStatus() == PppoeSubscriptionStatus.ACTIVE)
                .orElse(subscription);
        LocalDate expiry = current.getExpiryDate() != null ? current.getExpiryDate() : LocalDate.now().plusDays(30);
        radiusUserService.updateUserPlan(
                account.getUsername(),
                pkg.getMikrotikRateLimit(),
                expiry.atStartOfDay(EAT_ZONE).toLocalDateTime(),
                null,
                pkg.getIdleTimeoutSeconds(),
                toIntegerDataCap(pkg.getDataCapMb()),
                pkg.getLoginTimeWindow(),
                pkg.getAcctInterimIntervalSeconds());
        return expiry;
    }

    private FinancialDimensions buildDimensions(PppoeAccount account, CustomerUser customer,
                                                PppoeSubscription subscription, UUID transactionId) {
        Long stationId = account.getStationId() != null ? account.getStationId() : parseLong(customer.getStationId());
        Long packageId = null;
        UUID pppoePackageId = null;
        if (subscription != null && subscription.getPackageId() != null) {
            pppoePackageId = subscription.getPackageId();
            packageId = foldUuidToLong(subscription.getPackageId());
        }
        return FinancialDimensions.builder()
                .companyId(account.getCompanyId() != null ? account.getCompanyId() : customer.getCompanyId())
                .stationId(stationId)
                .routerId(account.getNetworkDeviceId())
                .customerId(customer.getIdxno())
                .serviceType("PPPOE")
                .pppoePackageId(pppoePackageId)
                .packageId(packageId)
                .transactionId(transactionId)
                .build();
    }

    private void settleInvoice(Long invoiceId, String companyId, String referenceNumber) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new ApiException("Invoice not found: " + invoiceId, HttpStatus.NOT_FOUND));
        if (!companyId.equals(invoice.getCompanyId())) {
            throw new ApiException("Invoice does not belong to the company scope", HttpStatus.FORBIDDEN);
        }
        if (!"UNPAID".equalsIgnoreCase(invoice.getStatus())) {
            throw new ApiException("Invoice " + invoice.getInvoiceNumber() + " is already " + invoice.getStatus(),
                    HttpStatus.BAD_REQUEST);
        }
        invoice.setStatus("PAID");
        invoice.setPaidAt(BusinessTime.nowEat());
        invoice.setPaymentReference(referenceNumber);
        invoiceRepository.save(invoice);
    }

    private UUID resolveCustomerUuid(PppoeAccount account, CustomerUser customer) {
        if (account.getCustomerId() != null) {
            return account.getCustomerId();
        }
        if (customer.getUserid() != null && customer.getUserid().matches("[0-9a-fA-F-]{36}")) {
            try {
                return UUID.fromString(customer.getUserid());
            } catch (IllegalArgumentException ignored) {
                // fall through to fail-closed
            }
        }
        throw new ApiException("Customer has no resolvable UUID identity", HttpStatus.BAD_REQUEST);
    }

    private String generateReceiptNumber() {
        return "MAN-" + BusinessTime.nowEat().format(RECEIPT_DATE_FORMAT)
                + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private Integer toIntegerDataCap(Long dataCapMb) {
        if (dataCapMb == null) {
            return null;
        }
        if (dataCapMb > Integer.MAX_VALUE) {
            throw new ApiException("Package data cap exceeds supported RADIUS provisioning range", HttpStatus.BAD_REQUEST);
        }
        return dataCapMb.intValue();
    }

    private Long foldUuidToLong(UUID uuid) {
        return uuid.getMostSignificantBits() ^ uuid.getLeastSignificantBits();
    }

    private Long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            log.warn("[ManualPayment] Unparseable station id '{}'", value);
            return null;
        }
    }
}