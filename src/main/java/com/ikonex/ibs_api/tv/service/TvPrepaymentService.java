package com.ikonex.ibs_api.tv.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.idempotency.IdempotencyCacheService;
import com.ikonex.ibs_api.common.idempotency.IdempotencyHeaderFilter;
import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerDeviceRepository;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.tv.dto.TvDeviceVerifyRequest;
import com.ikonex.ibs_api.tv.dto.TvDeviceVerifyResponse;
import com.ikonex.ibs_api.tv.dto.TvNearbyDevice;
import com.ikonex.ibs_api.tv.dto.TvPackageOption;
import com.ikonex.ibs_api.tv.dto.TvPaymentInitiateRequest;
import com.ikonex.ibs_api.tv.dto.TvPaymentInitiateResponse;
import com.ikonex.ibs_api.tv.dto.TvPaymentStatusResponse;
import com.ikonex.ibs_api.tv.exception.TvApiException;
import com.ikonex.ibs_api.tv.exception.TvErrorCodes;
import com.ikonex.ibs_api.tv.security.TvCaller;
import com.ikonex.ibs_api.tv.security.TvPortalTokenService;
import com.ikonex.ibs_api.tv.security.TvRateLimiter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * TV captive-portal purchase flow (BACKEND_API_CONCERNS #13-#16, #21).
 * <p>
 * Deliberately NOT one big transaction: the idempotency claim and the payment row
 * must be committed BEFORE the STK push, so a fast M-Pesa callback always finds
 * the row, a crashed request never re-pushes, and a failed initiation stays FAILED
 * instead of being rolled back into a 404.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TvPrepaymentService {

    public static final String INITIATE_ENDPOINT = "POST /api/v1/tv/payments/initiate";
    public static final String CURRENCY = "KES";
    static final String STATUS_INITIATION_FAILED = "INITIATION_FAILED";
    /** STK request may or may not have reached the phone; never reported as failed. */
    public static final String STATUS_INITIATION_UNKNOWN = "INITIATION_UNKNOWN";
    private static final String PHONE_PATTERN = "254[17]\\d{8}";
    private static final DateTimeFormatter TX_REF_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final CustomerUserRepository customerUserRepository;
    private final CustomerRepository customerRepository;
    private final CustomerDeviceRepository customerDeviceRepository;
    private final NetPackageRepository netPackageRepository;
    private final TriggerPaymentRepository triggerPaymentRepository;
    private final ServiceEntitlementRepository entitlementRepository;
    private final TvProvisioningService tvProvisioningService;
    private final TvPaymentProvisioningService tvPaymentProvisioningService;
    private final MpesaService mpesaService;
    private final JdbcTemplate jdbcTemplate;
    private final IdempotencyCacheService idempotencyCacheService;
    private final TvPortalTokenService portalTokenService;
    private final TvPortalTenantResolver tenantResolver;
    private final ObjectMapper objectMapper;
    private final TvRateLimiter rateLimiter;
    private final com.ikonex.ibs_api.networkdevice.service.HotspotSessionService hotspotSessionService;
    private final com.ikonex.ibs_api.domain.platformfee.FeeSuspensionGuard feeSuspensionGuard;
    private final com.ikonex.ibs_api.network.monitoring.service.RouterContactGuard routerContactGuard;
    private final com.ikonex.ibs_api.systemsetup.service.PackageRouterService packageRouterService;

    /** A PENDING payment older than this reads as TIMED_OUT (reconciliation window 30 min + slack). */
    @Value("${tv.payment.pending-timeout-minutes:35}")
    private long pendingTimeoutMinutes = 35;

    @Value("${tv.provisioning.retry-window-minutes:1440}")
    private long provisioningRetryWindowMinutes = 1440;

    @Value("${tv.payment.max-pending-per-mac:1}")
    int maxPendingPerMac = 1;

    @Value("${tv.payment.max-pending-per-payer:2}")
    int maxPendingPerPayer = 2;

    @Value("${tv.payment.checkout-write-attempts:3}")
    int checkoutWriteAttempts = 3;

    // ─────────────────────────────── verify ───────────────────────────────

    /**
     * @param jwtCaller     true when a staff/customer JWT is present; only then are
     *                      customer details returned (anonymous callers could otherwise
     *                      enumerate customers by phone)
     * @param serverClientIp client IP derived server-side (never from the body)
     */
    public TvDeviceVerifyResponse verify(TvDeviceVerifyRequest request, boolean jwtCaller, String serverClientIp) {
        rateLimiter.checkVerify(serverClientIp);
        String phone = normalizePhone(request.getCustomerPhone());
        // A device picked from the router's lease list arrives as a signed token, never as a typed MAC.
        TvPortalTokenService.PickedDevice picked = request.getDeviceToken() == null || request.getDeviceToken().isBlank()
                ? null : portalTokenService.verifyDeviceToken(request.getDeviceToken());
        String mac = normalizeMac(picked != null ? picked.mac() : request.getMacAddress());
        TvPortalTenantResolver.Tenant tenant = tenantResolver.resolve(
                serverClientIp, request.getClientIp(), request.getRouterIdentity(), request.getCompanyId());
        String company = tenant.companyCode();
        if (picked != null && picked.routerId() != null && tenant.routerId() != null
                && !picked.routerId().equals(tenant.routerId())) {
            throw new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.DEVICE_TOKEN_INVALID,
                    "The device list came from another hotspot; refresh it and pick your TV again");
        }

        // No customer lookup and no other-tenant check for anonymous callers: the
        // response must be identical for unknown, same-tenant and other-tenant phones.
        // Ownership is enforced at initiate and again at provisioning.
        List<String> warnings = new ArrayList<>();
        Optional<CustomerUser> existingUser = jwtCaller
                ? tvProvisioningService.findTenantCustomerUser(phone, company) : Optional.empty();
        boolean knownDevice = customerDeviceRepository.findInBoundCompany(mac).isPresent();
        // radacct only knows devices that already logged in, so a TV being bought for the
        // first time is looked up on the router itself. A router that cannot be asked gives no warning.
        if (picked == null && !knownDevice && !seenInRecentRadacct(mac)
                && !hotspotSessionService.macHasLeaseOn(tenant.routerId(), mac).orElse(tenant.routerId() != null)) {
            warnings.add("DEVICE_NOT_YET_SEEN_ON_NETWORK");
        }
        if (request.getSelectedPackageId() != null) {
            try {
                purchasablePrice(findTvPackage(request.getSelectedPackageId(), company));
            } catch (TvApiException e) {
                warnings.add("PACKAGE_NOT_PURCHASABLE");
            }
        }

        TvPortalTokenService.IssuedToken token = portalTokenService.issue(
                company, tenant.station(), tenant.routerId(), mac, phone);
        log.info("[TV-VERIFY] Issued portal token company={} station={} router={} via={}",
                company, tenant.station(), tenant.routerId(), tenant.resolvedVia());

        Long nearestStation = numericOrNull(tenant.station());
        if (nearestStation == null) {
            nearestStation = existingUser.map(CustomerUser::getStationId).map(TvPrepaymentService::numericOrNull).orElse(null);
        }
        return TvDeviceVerifyResponse.builder()
                .eligible(true)
                .existingCustomer(existingUser.map(this::existingCustomer).orElse(null))
                .nearestStationId(nearestStation)
                .recommendedPackages(packageOptions(company, mac, tenant.routerId()))
                .softWarnings(warnings)
                .portalToken(token.token())
                .portalTokenExpiresAt(token.expiresAt())
                .companyCode(company)
                .stationId(tenant.station())
                .normalizedPhone(phone)
                .normalizedMac(mac)
                .build();
    }

    // ─────────────────────────────── nearby ───────────────────────────────

    /** Devices on the caller's hotspot router, masked, each with a token verify accepts in place of a MAC. */
    public List<TvNearbyDevice> nearbyDevices(String portalClientIp, String serverClientIp) {
        rateLimiter.checkVerify(serverClientIp);
        return hotspotSessionService.leasesForPortalCaller(portalClientIp).stream()
                .limit(40)
                .map(lease -> TvNearbyDevice.builder()
                        .hostname(lease.hostname())
                        .maskedMac(lease.macAddress().substring(0, 8) + ":••:••:" + lease.macAddress().substring(15))
                        .deviceToken(portalTokenService.issueDeviceToken(lease.routerId(), lease.macAddress()))
                        .build())
                .toList();
    }

    // ─────────────────────────────── eligible ─────────────────────────────

    public List<TvPackageOption> eligiblePackages(TvCaller caller, String stationId, String macAddress) {
        String mac = macAddress == null || macAddress.isBlank() ? null : normalizeMac(macAddress);
        if (caller.isPortal()) {
            requireBinding(caller, mac, null);
            if (stationId != null && !stationId.isBlank() && caller.station() != null
                    && !stationId.trim().equalsIgnoreCase(caller.station())) {
                throw tokenMismatch("station");
            }
        }
        return packageOptions(caller.companyCode(), mac != null ? mac : caller.boundMac(), caller.routerId());
    }

    // ─────────────────────────────── initiate ─────────────────────────────

    public TvPaymentInitiateResponse initiate(TvPaymentInitiateRequest request, String rawIdempotencyKey, TvCaller caller,
                                              String serverClientIp) {
        if (!IdempotencyHeaderFilter.isValidKey(rawIdempotencyKey)) {
            throw new TvApiException(HttpStatus.BAD_REQUEST,
                    rawIdempotencyKey == null || rawIdempotencyKey.isBlank()
                            ? IdempotencyHeaderFilter.KEY_REQUIRED : IdempotencyHeaderFilter.KEY_INVALID,
                    "Idempotency-Key must be 8-120 characters of [A-Za-z0-9._:-]");
        }
        String key = rawIdempotencyKey.trim();
        String payerPhone = normalizePhone(request.getPhone());
        String mac = normalizeMac(request.getMacAddress());
        String company = caller.companyCode();

        // Owner (entitlement holder). A customer JWT is always its own owner and may
        // not name another customerId or phone; staff may name a customerId in their
        // tenant; a portal token owner is the phone the token binds.
        String ownerPhone;
        Long customerIdxno = null;
        if (caller.isCustomer()) {
            CustomerUser self = customerUserRepository.findByUsername(caller.username())
                    .orElseThrow(() -> new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.OWNER_MISMATCH,
                            "Customer account not found"));
            ownerPhone = normalizePhone(self.getPhoneNumber() == null ? "" : PhoneUtil.normalizeLenient(self.getPhoneNumber()));
            if (request.getCustomerPhone() != null && !request.getCustomerPhone().isBlank()
                    && !normalizePhone(request.getCustomerPhone()).equals(ownerPhone)) {
                throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.OWNER_MISMATCH,
                        "Customers can only buy for their own account");
            }
            customerIdxno = customerRepository.findByUsername(self.getUsername()).map(Customer::getIdxno).orElse(null);
        } else {
            ownerPhone = request.getCustomerPhone() == null || request.getCustomerPhone().isBlank()
                    ? payerPhone : normalizePhone(request.getCustomerPhone());
        }
        requireBinding(caller, mac, ownerPhone);

        // Every check below runs BEFORE the key is claimed: a rejected request never
        // spends the key, so the client can fix the body (e.g. confirm serverAmount)
        // and retry with the same key.
        NetPackage pkg = findTvPackage(request.getPackageId(), company);
        requireOfferedHere(pkg, caller.routerId());
        BigDecimal serverAmount = purchasablePrice(pkg);
        if (request.getSubmittedAmount() == null || request.getSubmittedAmount().compareTo(serverAmount) != 0) {
            throw amountMismatch(serverAmount, request.getSubmittedAmount(), pkg);
        }
        if (tvProvisioningService.phoneOwnedByOtherTenant(ownerPhone, company)) {
            throw phoneOtherTenant();
        }
        // no new purchase on a router (or company) suspended for unpaid system fees, as for hotspot
        try {
            feeSuspensionGuard.requireSalesAllowed(caller.routerId(), company);
        } catch (com.ikonex.ibs_api.common.exception.ApiException paused) {
            throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.SALES_PAUSED, paused.getMessage());
        }
        // nor on a router the system has lost all contact with, as for hotspot
        try {
            routerContactGuard.requireReachable(caller.routerId());
        } catch (com.ikonex.ibs_api.common.exception.ApiException unreachable) {
            throw new TvApiException(HttpStatus.SERVICE_UNAVAILABLE, TvErrorCodes.ROUTER_UNREACHABLE, unreachable.getMessage());
        }
        // customerId is honoured only for staff JWTs (never portal, never CUSTOMER/05).
        Long staffCustomerId = caller.isPortal() || caller.isCustomer() ? null : request.getCustomerId();
        if (staffCustomerId != null) {
            Customer customer = customerRepository.findById(staffCustomerId)
                    .orElseThrow(() -> new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, "TV_CUSTOMER_NOT_FOUND",
                            "customerId does not exist"));
            if (customer.getCompanyId() != null && !customer.getCompanyId().isBlank()
                    && !customer.getCompanyId().trim().equalsIgnoreCase(company)) {
                throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.TENANT_FORBIDDEN,
                        "customerId belongs to another company");
            }
            customerIdxno = staffCustomerId;
        }

        String scope = caller.idempotencyScope();
        String bodyHash = sha256(canonicalBody(company, pkg.getIdxno(), serverAmount, payerPhone, ownerPhone, mac, customerIdxno));
        String scopedKey = "tv1:" + sha256(scope + "\n" + INITIATE_ENDPOINT + "\n" + key);

        IdempotencyCacheService.Claim claim = idempotencyCacheService.claim(key, scope, INITIATE_ENDPOINT, bodyHash);
        switch (claim.outcome()) {
            case BODY_MISMATCH -> throw keyReused();
            case IN_PROGRESS -> throw inProgress();
            case REPLAY -> {
                return replay(claim.cached());
            }
            case ACQUIRED -> { /* proceed */ }
        }

        // Durable backstop past cache retention or after a crashed winner: the payment
        // row for this scoped key already exists, so answer from it, never re-push.
        Optional<TriggerPayment> prior = triggerPaymentRepository.findByIdempotencyKey(scopedKey);
        if (prior.isPresent()) {
            return answerFromExistingPayment(prior.get(), key, scope, bodyHash, pkg, serverAmount, payerPhone, mac);
        }

        // A new STK push is about to be sent: only now charge the rate limits and
        // enforce the outstanding-payment caps (replays above are free).
        try {
            rateLimiter.checkInitiate(serverClientIp, mac, payerPhone, scope);
            enforcePendingCaps(mac, payerPhone);
        } catch (RuntimeException e) {
            idempotencyCacheService.release(key, scope, INITIATE_ENDPOINT);
            throw e;
        }

        TriggerPayment payment;
        String txRef = "TV-" + BusinessTime.nowEat().format(TX_REF_TIME)
                + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        try {
            // No guest customer is created here: portal owners are created (or matched)
            // only after settlement, inside the provisioning transaction.
            payment = triggerPaymentRepository.save(TriggerPayment.builder()
                    .packageId(pkg.getIdxno().intValue())
                    .datecreated(BusinessTime.nowEat())
                    .paymentmode("mpesa")
                    .customerNumber(payerPhone)
                    .verifyPhone(ownerPhone)
                    .customerIdxno(customerIdxno)
                    .issuccessfull(false)
                    .status("PENDING_USER_PIN")
                    .amount(serverAmount)
                    .companyId(company)
                    .stationId(numericOrNull(caller.station()))
                    .stationCode(caller.station())
                    .routerId(caller.routerId())
                    .transactionReference(txRef)
                    .macAddress(mac)
                    .idempotencyKey(scopedKey)
                    .idempotencyBodyHash(bodyHash)
                    .provisioningAttempts(0)
                    .build());
        } catch (DataIntegrityViolationException race) {
            // Unique idempotency_key: a concurrent winner (after a stale takeover) owns it.
            throw inProgress();
        } catch (RuntimeException e) {
            // Nothing was sent to M-Pesa: free the key so the client can retry it.
            idempotencyCacheService.release(key, scope, INITIATE_ENDPOINT);
            throw e;
        }

        StkOutcome outcome = pushStk(payerPhone, serverAmount, txRef, pkg, company);
        if (outcome.kind() != StkOutcome.Kind.ACCEPTED) {
            String status = outcome.kind() == StkOutcome.Kind.REJECTED ? STATUS_INITIATION_FAILED : STATUS_INITIATION_UNKNOWN;
            triggerPaymentRepository.setInitiationOutcome(payment.getId(), status, BusinessTime.nowEat());
            TvApiException failure = outcome.kind() == StkOutcome.Kind.REJECTED
                    ? stkNotAccepted(txRef) : stkOutcomeUnknown(txRef);
            completeQuietly(key, scope, failure.getStatus().value(), failure.getData());
            throw failure;
        }
        StkPushResponseDto stk = outcome.response();
        attachCheckoutWithRetry(payment.getId(), stk, txRef);

        TvPaymentInitiateResponse response = initiateResponse(txRef, stk.getCheckoutRequestID(), serverAmount, false);
        completeQuietly(key, scope, HttpStatus.CREATED.value(), response);
        return response;
    }

    // ─────────────────────────────── status ───────────────────────────────

    /** Read-only: never calls M-Pesa, posts to the ledger or provisions. */
    public TvPaymentStatusResponse status(String transactionRef, TvCaller caller) {
        TriggerPayment payment = triggerPaymentRepository.findByTransactionReference(transactionRef)
                .filter(p -> isTvPackage(p.getPackageId()))
                .filter(p -> canRead(p, caller))
                .orElseThrow(() -> new TvApiException(HttpStatus.NOT_FOUND, TvErrorCodes.TRANSACTION_NOT_FOUND,
                        "TV transaction not found"));
        return toStatus(payment, BusinessTime.nowEat());
    }

    TvPaymentStatusResponse toStatus(TriggerPayment payment, LocalDateTime nowEat) {
        String state = paymentState(payment, nowEat);
        boolean settled = "SETTLED".equals(state);
        String provisioningState = "NOT_APPLICABLE";
        String failureCode = null;
        if (settled) {
            int attempts = payment.getProvisioningAttempts() == null ? 0 : payment.getProvisioningAttempts();
            LocalDateTime settledAt = payment.getSettledAt() != null ? payment.getSettledAt() : payment.getDatecreated();
            boolean windowOver = settledAt != null && settledAt.plusMinutes(provisioningRetryWindowMinutes).isBefore(nowEat);
            boolean macMissing = payment.getMacAddress() == null || payment.getMacAddress().isBlank()
                    || "DEVICE_MAC_MISSING".equals(payment.getProvisioningLastError());
            if (payment.getProvisionedAt() != null) {
                provisioningState = "PROVISIONED";
            } else if (macMissing) {
                provisioningState = "PARKED";
                failureCode = "DEVICE_MAC_MISSING";
            } else if (attempts >= tvPaymentProvisioningService.maxAttempts() || windowOver) {
                provisioningState = "PARKED";
                failureCode = "RETRIES_EXHAUSTED";
            } else if (attempts > 0) {
                provisioningState = "RETRYING";
                failureCode = "PROVISIONING_ERROR";
            } else {
                provisioningState = "PENDING";
            }
        }
        Optional<ServiceEntitlement> entitlement = payment.getTvEntitlementId() == null ? Optional.empty()
                : entitlementRepository.findById(payment.getTvEntitlementId());
        return TvPaymentStatusResponse.builder()
                .transactionReference(payment.getTransactionReference())
                .state(state)
                .provisioningState(provisioningState)
                .settledAt(settled ? ApiTime.fromEat(payment.getSettledAt()) : null)
                .failedReason("FAILED".equals(state) ? failedReason(payment.getStatus()) : null)
                .provisionedAt(ApiTime.fromEat(payment.getProvisionedAt()))
                .provisioningAttempts(payment.getProvisioningAttempts() == null ? 0 : payment.getProvisioningAttempts())
                .provisioningFailureCode(failureCode)
                .pendingReason("PENDING".equals(state) ? pendingReason(payment) : null)
                .supportReference(payment.getTransactionReference())
                .mpesaReceipt(settled ? payment.getMpesaReceipt() : null)
                .amount(payment.getAmount() == null ? null : payment.getAmount().setScale(2, RoundingMode.HALF_UP))
                .currency(CURRENCY)
                .tvEntitlementExpiresAt(entitlement.map(ServiceEntitlement::getExpiresAt).map(ApiTime::fromEat).orElse(null))
                .build();
    }

    /**
     * SETTLED is decided by issuccessfull alone, which nothing ever resets once the
     * money landed (the callback ignores replays of settled payments), so SETTLED
     * never regresses whatever status text later lands on the row.
     */
    String paymentState(TriggerPayment payment, LocalDateTime nowEat) {
        String status = payment.getStatus();
        if (Boolean.TRUE.equals(payment.getIssuccessfull()) || "COMPLETED".equalsIgnoreCase(status)) {
            return "SETTLED";
        }
        if (status != null && (status.startsWith("FAILED") || STATUS_INITIATION_FAILED.equals(status))) {
            return "FAILED";
        }
        if (STATUS_INITIATION_UNKNOWN.equals(status)) {
            // Money may have been taken: stays PENDING (never FAILED/TIMED_OUT) until the
            // orphan matcher links a confirmation or support resolves it.
            return "PENDING";
        }
        LocalDateTime created = payment.getDatecreated();
        if (created != null && created.plusMinutes(pendingTimeoutMinutes).isBefore(nowEat)) {
            return "TIMED_OUT";
        }
        return "PENDING";
    }

    /** Why a PENDING payment needs attention, or null. */
    static String pendingReason(TriggerPayment payment) {
        if (Boolean.TRUE.equals(payment.getIssuccessfull()) || !STATUS_INITIATION_UNKNOWN.equals(payment.getStatus())) {
            return null;
        }
        return TvOrphanCallbackMatcher.AMBIGUOUS.equals(payment.getProvisioningLastError())
                ? "UNDER_REVIEW" : "STK_OUTCOME_UNKNOWN";
    }

    private boolean canRead(TriggerPayment payment, TvCaller caller) {
        if (caller.isPortal()) {
            return equalsIgnoreCase(payment.getCompanyId(), caller.companyCode())
                    && caller.boundMac().equals(payment.getMacAddress())
                    && (caller.boundPhone().equals(payment.getVerifyPhone())
                    || caller.boundPhone().equals(payment.getCustomerNumber()));
        }
        if (caller.isSysadmin() && caller.companyCode() == null) {
            return true;
        }
        if (!equalsIgnoreCase(payment.getCompanyId(), caller.companyCode())) {
            return false;
        }
        if (caller.isCustomer()) {
            String phone = customerUserRepository.findByUsername(caller.username())
                    .map(CustomerUser::getPhoneNumber).map(PhoneUtil::normalizeLenient).orElse(null);
            return phone != null && (phone.equals(payment.getVerifyPhone()) || phone.equals(payment.getCustomerNumber()));
        }
        return true;
    }

    // ─────────────────────────────── STK ──────────────────────────────────

    record StkOutcome(Kind kind, StkPushResponseDto response) {
        enum Kind { ACCEPTED, REJECTED, UNKNOWN }
    }

    /**
     * Classifies the STK push. Only proof that no prompt reached the phone is
     * REJECTED: a failure before the request left this server (credentials, OAuth),
     * a Daraja 4xx, or a Daraja answer with a non-zero ResponseCode and no checkout
     * id. Timeouts, transport errors, 5xx and empty answers are UNKNOWN: the prompt
     * may be on the phone and the customer may pay, so the payment is never reported
     * as "no money taken".
     */
    StkOutcome pushStk(String payerPhone, BigDecimal amount, String txRef, NetPackage pkg, String company) {
        MpesaService.PreparedStkPush prepared;
        try {
            prepared = mpesaService.prepareStkPush(payerPhone, amount.toBigIntegerExact().toString(), txRef,
                    "TV Package " + pkg.getPackageName(), company);
        } catch (Exception e) {
            log.error("[TV-INITIATE] STK push not sent for {} (preparation failed): {}", txRef, e.getMessage());
            return new StkOutcome(StkOutcome.Kind.REJECTED, null);
        }
        StkPushResponseDto stk;
        try {
            stk = mpesaService.sendStkPush(prepared);
        } catch (MpesaService.StkPushHttpException e) {
            log.error("[TV-INITIATE] Daraja HTTP {} for {}", e.getStatusCode(), txRef);
            return new StkOutcome(e.isDefinitiveRejection() ? StkOutcome.Kind.REJECTED : StkOutcome.Kind.UNKNOWN, null);
        } catch (Exception e) {
            log.error("[TV-INITIATE] STK outcome unknown for {}: {}", txRef, e.toString());
            return new StkOutcome(StkOutcome.Kind.UNKNOWN, null);
        }
        if (stk != null && stk.getCheckoutRequestID() != null && !stk.getCheckoutRequestID().isBlank()) {
            return new StkOutcome(StkOutcome.Kind.ACCEPTED, stk);
        }
        boolean refused = stk != null && stk.getResponseCode() != null && !"0".equals(stk.getResponseCode().trim());
        return new StkOutcome(refused ? StkOutcome.Kind.REJECTED : StkOutcome.Kind.UNKNOWN, null);
    }

    /**
     * The prompt is on the phone: the checkout id MUST reach the row or the callback
     * is orphaned. Retries a few times; if every write fails the row stays
     * PENDING_USER_PIN without a checkout id and TvOrphanCallbackMatcher can still
     * link the callback by payer phone, amount and time.
     */
    void attachCheckoutWithRetry(UUID paymentId, StkPushResponseDto stk, String txRef) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= checkoutWriteAttempts; attempt++) {
            try {
                int attached = triggerPaymentRepository.attachCheckoutRequestId(paymentId, stk.getCheckoutRequestID(),
                        stk.getMerchantRequestID(), "PENDING_USER_PIN", BusinessTime.nowEat());
                if (attached == 1) {
                    return;
                }
                // 0 rows: the row is gone or already holds another checkout id. Retrying cannot help.
                log.error("[TV-INITIATE] checkoutRequestId {} not stored on {}: row missing or already linked",
                        stk.getCheckoutRequestID(), txRef);
                break;
            } catch (RuntimeException e) {
                last = e;
                log.warn("[TV-INITIATE] Saving checkoutRequestId {} on {} failed (attempt {}/{})",
                        stk.getCheckoutRequestID(), txRef, attempt, checkoutWriteAttempts);
                sleepQuietly(200L * attempt);
            }
        }
        log.error("[TV-INITIATE] STK accepted (checkoutRequestId={}) but it could not be saved on {}; "
                + "marking INITIATION_UNKNOWN so the orphan matcher can link it", stk.getCheckoutRequestID(), txRef, last);
        // The explicit marker is what makes the row an orphan-match candidate; a bare
        // PENDING_USER_PIN without checkout id is indistinguishable from a push in flight.
        try {
            triggerPaymentRepository.setInitiationOutcome(paymentId, STATUS_INITIATION_UNKNOWN, BusinessTime.nowEat());
        } catch (RuntimeException e) {
            log.error("[TV-INITIATE] Could not mark {} INITIATION_UNKNOWN; support must link {} by hand",
                    txRef, stk.getCheckoutRequestID(), e);
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    /** At most {@code tv.payment.max-pending-per-mac} / {@code -per-payer} open payments. */
    void enforcePendingCaps(String mac, String payerPhone) {
        LocalDateTime since = BusinessTime.nowEat().minusMinutes(pendingTimeoutMinutes);
        List<String> byMac = triggerPaymentRepository.findOpenReferencesByMac(mac, since);
        if (maxPendingPerMac > 0 && byMac.size() >= maxPendingPerMac) {
            throw alreadyPending(byMac.get(0));
        }
        List<String> byPayer = triggerPaymentRepository.findOpenReferencesByPayer(payerPhone, since);
        if (maxPendingPerPayer > 0 && byPayer.size() >= maxPendingPerPayer) {
            throw alreadyPending(byPayer.get(0));
        }
    }

    private static TvApiException alreadyPending(String txRef) {
        return new TvApiException(HttpStatus.CONFLICT, TvErrorCodes.PAYMENT_ALREADY_PENDING,
                "A payment for this device or phone is still pending; finish or wait for it before starting another",
                Map.of("transactionReference", txRef == null ? "" : txRef));
    }

    // ─────────────────────────────── helpers ──────────────────────────────

    private TvPaymentInitiateResponse answerFromExistingPayment(TriggerPayment payment, String key, String scope,
                                                                String bodyHash, NetPackage pkg, BigDecimal serverAmount,
                                                                String payerPhone, String mac) {
        // The stored canonical body hash covers owner phone and customerId too; the
        // field comparison is only for rows written before the hash column existed.
        boolean sameBody = payment.getIdempotencyBodyHash() != null
                ? payment.getIdempotencyBodyHash().equals(bodyHash)
                : payment.getPackageId() != null && payment.getPackageId().longValue() == pkg.getIdxno()
                && serverAmount.compareTo(payment.getAmount() == null ? BigDecimal.ZERO : payment.getAmount()) == 0
                && payerPhone.equals(payment.getCustomerNumber())
                && mac.equals(payment.getMacAddress());
        if (!sameBody) {
            idempotencyCacheService.release(key, scope, INITIATE_ENDPOINT);
            throw keyReused();
        }
        if (STATUS_INITIATION_FAILED.equals(payment.getStatus()) || STATUS_INITIATION_UNKNOWN.equals(payment.getStatus())) {
            TvApiException failure = STATUS_INITIATION_FAILED.equals(payment.getStatus())
                    ? stkNotAccepted(payment.getTransactionReference())
                    : stkOutcomeUnknown(payment.getTransactionReference());
            completeQuietly(key, scope, failure.getStatus().value(), failure.getData());
            throw failure;
        }
        if (payment.getCheckoutRequestId() == null || payment.getCheckoutRequestId().isBlank()) {
            throw inProgress();
        }
        TvPaymentInitiateResponse response = initiateResponse(payment.getTransactionReference(),
                payment.getCheckoutRequestId(), serverAmount, true);
        completeQuietly(key, scope, HttpStatus.CREATED.value(), initiateResponse(payment.getTransactionReference(),
                payment.getCheckoutRequestId(), serverAmount, false));
        return response;
    }

    private TvPaymentInitiateResponse replay(IdempotencyCacheService.CachedResponse cached) {
        try {
            if (cached.status() >= 200 && cached.status() < 300) {
                TvPaymentInitiateResponse response = objectMapper.readValue(cached.body(), TvPaymentInitiateResponse.class);
                response.setReplayed(true);
                return response;
            }
            Map<String, String> data = objectMapper.readValue(cached.body(), new TypeReference<Map<String, String>>() { });
            throw new TvApiException(HttpStatus.valueOf(cached.status()), data.getOrDefault("code", "TV_ERROR"),
                    data.getOrDefault("detail", "Replayed error"), data);
        } catch (TvApiException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Unreadable idempotency record", e);
        }
    }

    private void completeQuietly(String key, String scope, int status, Object body) {
        try {
            idempotencyCacheService.complete(key, scope, INITIATE_ENDPOINT, status, objectMapper.writeValueAsString(body));
        } catch (Exception e) {
            // The payment row (unique scoped idempotency_key) still guarantees no second push.
            log.error("[TV-INITIATE] Could not record idempotent response for scope {}", scope, e);
        }
    }

    private TvPaymentInitiateResponse initiateResponse(String txRef, String checkoutRequestId, BigDecimal amount, boolean replayed) {
        return TvPaymentInitiateResponse.builder()
                .transactionReference(txRef)
                .mpesaStkPushTriggered(true)
                .checkoutRequestId(checkoutRequestId)
                .statusUrl("/api/v1/tv/payments/" + txRef + "/status")
                .replayed(replayed)
                .validationOutcome(TvPaymentInitiateResponse.ValidationOutcome.builder()
                        .valid(true)
                        .serverAmount(amount)
                        .currency(CURRENCY)
                        .message("TV prepayment accepted")
                        .build())
                .build();
    }

    /**
     * Same per-router rule as the hotspot portal: a package switched off for this router is
     * neither listed nor sold here. An unknown router (a staff caller) gets packages offered
     * on every router only.
     */
    void requireOfferedHere(NetPackage pkg, Long routerId) {
        if (!packageRouterService.offeredOn(pkg, routerId)) {
            throw new TvApiException(HttpStatus.CONFLICT,
                    com.ikonex.ibs_api.systemsetup.service.PackageRouterService.PACKAGE_NOT_OFFERED_HERE,
                    "This TV package is not available at this location. Please choose another package.");
        }
    }

    List<TvPackageOption> packageOptions(String companyCode, String mac, Long routerId) {
        boolean knownTvDevice = mac != null && customerDeviceRepository.findInBoundCompany(mac)
                .map(device -> "TV".equalsIgnoreCase(device.getServiceType()))
                .orElse(false);
        return netPackageRepository.findPurchasableTvPackages(companyCode).stream()
                .filter(pkg -> packageRouterService.offeredOn(pkg, routerId))
                .map(pkg -> toOption(pkg, knownTvDevice))
                .toList();
    }

    NetPackage findTvPackage(Long packageId, String companyCode) {
        if (packageId == null) {
            throw new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.PACKAGE_NOT_FOUND, "TV package not found");
        }
        NetPackage pkg = netPackageRepository.findById(packageId)
                .orElseThrow(() -> new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.PACKAGE_NOT_FOUND,
                        "TV package not found"));
        if (!isTv(pkg)) {
            throw new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.PACKAGE_NOT_TV,
                    "Package is not a TV package; use a packageId from /api/v1/tv/packages/eligible");
        }
        boolean tenantOk = pkg.getCompanyId() == null || pkg.getCompanyId().isBlank()
                || pkg.getCompanyId().trim().equalsIgnoreCase(companyCode);
        if (!Boolean.TRUE.equals(pkg.getActiveStatus()) || !Boolean.TRUE.equals(pkg.getIsApproved()) || !tenantOk) {
            throw new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.PACKAGE_UNAVAILABLE,
                    "TV package is not available");
        }
        return pkg;
    }

    /** Server price at scale 2; M-Pesa STK only takes whole shillings, so cents are refused, never truncated. */
    static BigDecimal purchasablePrice(NetPackage pkg) {
        String reason = unavailableReason(pkg);
        if (reason != null) {
            throw new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.PACKAGE_PRICE_INVALID,
                    "TV package price cannot be charged over M-Pesa", Map.of("reason", reason));
        }
        return pkg.getPrice().setScale(2, RoundingMode.UNNECESSARY);
    }

    static String unavailableReason(NetPackage pkg) {
        BigDecimal price = pkg.getPrice();
        if (price == null || price.signum() <= 0) {
            return "PRICE_MISSING";
        }
        if (price.stripTrailingZeros().scale() > 0) {
            return "PRICE_NOT_WHOLE_SHILLINGS";
        }
        return null;
    }

    private TvPackageOption toOption(NetPackage pkg, boolean knownTvDevice) {
        String reason = unavailableReason(pkg);
        return TvPackageOption.builder()
                .packageId(pkg.getIdxno())
                .name(pkg.getPackageName())
                .validityLabel(validityLabel(pkg))
                .speedLabel(speedLabel(pkg))
                .price(pkg.getPrice() == null ? null : pkg.getPrice().setScale(2, RoundingMode.HALF_UP))
                .currency(CURRENCY)
                .availableForDevice(reason == null)
                .unavailableReason(reason)
                .notes(knownTvDevice ? "Known TV device" : null)
                .build();
    }

    /** JWT callers only (see verify). */
    private TvDeviceVerifyResponse.ExistingCustomer existingCustomer(CustomerUser user) {
        Optional<Customer> customer = customerRepository.findByUsername(user.getUsername());
        String name = user.getFullName() != null && !user.getFullName().isBlank() ? user.getFullName().trim() : user.getFirstname();
        return TvDeviceVerifyResponse.ExistingCustomer.builder()
                .id(customer.map(Customer::getIdxno).orElse(user.getIdxno()))
                .name(name)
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

    private boolean isTvPackage(Integer packageId) {
        return packageId != null && netPackageRepository.findById(packageId.longValue()).map(TvPrepaymentService::isTv).orElse(false);
    }

    private static boolean isTv(NetPackage pkg) {
        return "TV".equalsIgnoreCase(pkg.getPackageCategory()) || "TV".equalsIgnoreCase(pkg.getServiceType());
    }

    private static String failedReason(String status) {
        if (status == null) {
            return null;
        }
        if (STATUS_INITIATION_FAILED.equals(status)) {
            return TvErrorCodes.STK_NOT_ACCEPTED;
        }
        return status.startsWith("FAILED: ") ? status.substring("FAILED: ".length()) : status;
    }

    static String canonicalBody(String company, Long packageId, BigDecimal amount, String payerPhone,
                                String ownerPhone, String mac, Long customerId) {
        return "v1|company=" + company.toUpperCase(Locale.ROOT)
                + "|package=" + packageId
                + "|amount=" + amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString()
                + "|payer=" + payerPhone
                + "|owner=" + ownerPhone
                + "|mac=" + mac
                + "|customerId=" + (customerId == null ? "" : customerId);
    }

    static String normalizePhone(String phone) {
        String normalized = PhoneUtil.normalizeLenient(phone);
        if (normalized == null || !normalized.matches(PHONE_PATTERN)) {
            throw new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.INVALID_PHONE,
                    "Phone must be a Kenyan mobile number: 07XXXXXXXX, 01XXXXXXXX or 2547/2541XXXXXXXX");
        }
        return normalized;
    }

    static String normalizeMac(String mac) {
        try {
            return MacUtils.normalize(mac);
        } catch (IllegalArgumentException ex) {
            throw new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.INVALID_MAC,
                    "MAC address must contain 12 hex digits, e.g. AA:BB:CC:DD:EE:FF");
        }
    }

    private void requireBinding(TvCaller caller, String mac, String phone) {
        if (!caller.isPortal()) {
            return;
        }
        if (mac != null && !mac.equals(caller.boundMac())) {
            throw tokenMismatch("device");
        }
        if (phone != null && !phone.equals(caller.boundPhone())) {
            throw tokenMismatch("phone");
        }
    }

    private static TvApiException tokenMismatch(String field) {
        return new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.PORTAL_TOKEN_MISMATCH,
                "TV portal token was issued for a different " + field, Map.of("field", field));
    }

    private static TvApiException amountMismatch(BigDecimal serverAmount, BigDecimal submitted, NetPackage pkg) {
        return new TvApiException(HttpStatus.CONFLICT, TvErrorCodes.AMOUNT_MISMATCH,
                "The package price changed; confirm serverAmount and resubmit",
                Map.of("serverAmount", serverAmount.toPlainString(),
                        "submittedAmount", submitted == null ? "" : submitted.toPlainString(),
                        "currency", CURRENCY,
                        "packageId", String.valueOf(pkg.getIdxno())));
    }

    private static TvApiException keyReused() {
        return new TvApiException(HttpStatus.UNPROCESSABLE_ENTITY, TvErrorCodes.IDEMPOTENCY_KEY_REUSED,
                "This Idempotency-Key was already used with a different request; generate a new key for a new purchase");
    }

    private static TvApiException inProgress() {
        return new TvApiException(HttpStatus.CONFLICT, TvErrorCodes.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                "A request with this Idempotency-Key is still being processed; retry shortly with the same key",
                Map.of("retryAfterSeconds", "3"));
    }

    private static TvApiException stkNotAccepted(String txRef) {
        return new TvApiException(HttpStatus.BAD_GATEWAY, TvErrorCodes.STK_NOT_ACCEPTED,
                "M-Pesa did not accept the payment request; no money was taken. Start a new purchase with a new Idempotency-Key",
                Map.of("transactionReference", txRef));
    }

    private static TvApiException stkOutcomeUnknown(String txRef) {
        return new TvApiException(HttpStatus.BAD_GATEWAY, TvErrorCodes.STK_OUTCOME_UNKNOWN,
                "We could not confirm whether the M-Pesa prompt reached the phone. Do not pay again; "
                        + "check the status or contact support with the transaction reference",
                Map.of("transactionReference", txRef, "statusUrl", "/api/v1/tv/payments/" + txRef + "/status"));
    }

    private static TvApiException phoneOtherTenant() {
        return new TvApiException(HttpStatus.CONFLICT, TvErrorCodes.CUSTOMER_PHONE_OTHER_TENANT,
                "This phone is registered with another provider; contact support");
    }

    private static Long numericOrNull(String value) {
        return value != null && value.matches("\\d{1,18}") ? Long.valueOf(value) : null;
    }

    private static boolean equalsIgnoreCase(String a, String b) {
        return a != null && b != null && a.trim().equalsIgnoreCase(b.trim());
    }

    private static String sha256(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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
}
