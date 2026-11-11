package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.radius.RadacctByteMath;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.entity.*;
import com.ikonex.ibs_api.networkdevice.repository.*;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.networkdevice.util.RouterCredentialService;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.systemsetup.service.NetPackageGuard;
import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import org.springframework.security.access.AccessDeniedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.annotation.PreDestroy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.hibernate.Hibernate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import com.ikonex.ibs_api.networkdevice.portal.PortalRouterContext;
import com.ikonex.ibs_api.platform.tenancy.TenantTaskDecorator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotSessionService {

    /** Optional so that tests building this class by hand need not supply it. */
    private com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker radiusSecretTracker;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRadiusPasswordTracker(com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker tracker) {
        this.radiusSecretTracker = tracker;
    }


    /** The zero/placeholder MAC the frontend falls back to outside a router redirect. */
    private static final String ZERO_MAC_ADDRESS = "00:00:00:00:00:00";
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");
    private static final DateTimeFormatter VOUCHER_BATCH_FORMAT =
            DateTimeFormatter.ofPattern("'VBH-'yyyyMMdd'-'HHmmss");
    private static final DecimalFormat KSH_FORMAT = new DecimalFormat("0.##");

    private final HotspotSessionRepository sessionRepository;
    private final DeviceMacHistoryRepository macHistoryRepository;
    private final NetworkDeviceRepository deviceRepository;
    private final RouterCredentialService routerCredentialService;
    private final MikrotikClient mikrotikClient;
    private final NetPackageRepository netPackageRepository;
    private final MpesaService mpesaService;
    private final HotspotRadiusService hotspotRadiusService;

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final NetPackageGuard netPackageGuard;
    /** Injected by Spring; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.systemsetup.service.PackageRouterService packageRouterService;
    /** Injected by Spring; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.domain.platformfee.FeeSuspensionGuard feeSuspensionGuard;
    /** Injected by Spring; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.network.monitoring.service.RouterContactGuard routerContactGuard;
    private final VoucherIdempotencyService voucherIdempotencyService;
    private final ScopedQueryService scopedQueryService;
    private final ExecutorService mikrotikCleanupExecutor = Executors.newSingleThreadExecutor();
    /**
     * Logs a paid customer in on the router after the payment is settled. Its own threads: the
     * M-Pesa callback used to wait for the router (7.5 s on 20 Oct over the site tunnel) before
     * Safaricom got its answer, although the voucher already worked.
     */
    private final ExecutorService hotspotLoginExecutor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "hotspot-auto-login");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicBoolean timezoneLogged = new AtomicBoolean(false);

    @Value("${hotspot.radius.only:true}")
    private boolean radiusOnlyMode;

    /** OFF | LOG | ENFORCE: is a client naming a signed router really on that router's hotspot network? */
    @Value("${hotspot.router-id.host-check:LOG}")
    private String portalHostCheck = "LOG";

    private static final java.util.Set<String> LEGACY_RESOLUTIONS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Emergency switch: restore the legacy "lowest-id MikroTik" guess when the router can't be identified. */
    @Value("${hotspot.device-resolution.allow-first-active-fallback:false}")
    private boolean allowFirstActiveDeviceFallback;

    @Value("${mikrotik.walled-garden.api-host:}")
    private String walledGardenApiHost;

    @Value("${mikrotik.walled-garden.extra-hosts:}")
    private List<String> walledGardenExtraHosts;

    @Value("${mpesa.trusted-cidrs:}")
    private List<String> mpesaTrustedCidrs;

    /** How long an unanswered M-Pesa prompt blocks another one to the same number. 0 switches it off. */
    @Value("${hotspot.stk.resend-block-seconds:75}")
    private long stkResendBlockSeconds = 75;

    /** A paid package's time starts at its first sign-in, not at payment (owner, 2026-11-10). */
    @Value("${hotspot.validity-from-first-sign-in:true}")
    private boolean validityFromFirstSignIn = true;

    /** The longest a paid package waits for its first sign-in (and never longer than the package). */
    @Value("${hotspot.first-sign-in-window-minutes:180}")
    private long firstSignInWindowMinutes = 180;

    /** One SMS per M-Pesa purchase with its code and how to get back online (owner, 2026-11-06). */
    @Value("${hotspot.purchase-sms.enabled:${HOTSPOT_PURCHASE_SMS_ENABLED:true}}")
    private boolean purchaseSmsEnabled = true;

    /** Injected by Spring; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.customer.service.SmsService smsService;

    /** Injected by Spring; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ReconnectAttemptLimiter reconnectAttemptLimiter;

    public HotspotSession initiateSession(HotspotPaymentRequest request) {
        PreparedHotspotPayment prepared = prepareHotspotPayment(request);
        StkPushResponseDto stkResponse = sendHotspotStkPush(prepared);
        return recordHotspotStkAccepted(prepared.paymentId(), stkResponse);
    }

    public StkPushResponseDto sendHotspotStkPush(PreparedHotspotPayment prepared) {
        try {
            StkPushResponseDto stkResponse = mpesaService.initiateStkPush(
                    prepared.phone(),
                    prepared.amount(),
                    prepared.accountRef(),
                    prepared.transactionDesc(),
                    prepared.companyId()
            );
            log.info("[Hotspot] STK push sent to: {}", prepared.phone());
            if (stkResponse == null || !"0".equals(stkResponse.getResponseCode())
                    || stkResponse.getCheckoutRequestID() == null || stkResponse.getCheckoutRequestID().isBlank()) {
                markHotspotPaymentInitiationFailed(prepared.paymentId());
                throw new ApiException("M-Pesa did not accept the STK push", HttpStatus.BAD_GATEWAY);
            }
            return stkResponse;
        } catch (Exception e) {
            if (!(e instanceof ApiException)) {
                markHotspotPaymentInitiationFailed(prepared.paymentId());
            }
            log.error("[Hotspot] STK push failed for {}: {}", prepared.phone(), e.getMessage());
            if (e instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new ApiException("Unable to initiate M-Pesa STK push", HttpStatus.BAD_GATEWAY);
        }
    }

    // ── STEP 1: Initiate payment — create PENDING session + linked payment ─
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
    public PreparedHotspotPayment prepareHotspotPayment(HotspotPaymentRequest request) {
        // #17: the captive portal sells hotspot AND TV packages through this path
        // (TV settles via the TV plane in UnifiedPaymentCallbackService), so both
        // products are allowed; anything else (e.g. PPPoE) is 422. Only existence is
        // checked here; tenant + state are checked once the serving router is known.
        NetPackage pkg = request.getPackageId() == null ? null
                : netPackageRepository.findById(request.getPackageId()).orElse(null);
        if (pkg == null) {
            throw new CodedApiException(NetPackageGuard.PACKAGE_NOT_FOUND,
                    "Package not found: " + request.getPackageId(), HttpStatus.NOT_FOUND);
        }

        // MAC resolution — with CNA safeguard. iOS/Android WebSheet strips the
        // router's `mac`/`ip` redirect params, so the frontend can legitimately
        // submit 00:00:00:00:00:00 + empty IP. The zero MAC is a *valid*
        // 12-hex value for MacUtils (it never throws); treat it as "missing"
        // and resolve the real hardware MAC from the router's active-host table
        // below, before we ever persist 00:00:00:00:00:00.
        String mac = null;
        String requestedMac = request.getMacAddress() != null && !request.getMacAddress().isBlank()
                ? request.getMacAddress()
                : request.getClientMac();
        if (requestedMac != null && !requestedMac.isBlank()) {
            String normalized = MacUtils.normalize(requestedMac);
            if (!ZERO_MAC_ADDRESS.equals(normalized)) {
                mac = normalized;
            }
        }

        // Normalize phone to canonical 254XXXXXXXXX so the M-Pesa callback — which looks up
        // the PENDING session via PhoneUtil.normalizePhone(...) — matches on exact equality.
        if (request.getPhone() == null || request.getPhone().isBlank()) {
            throw new ApiException("Phone number is required", HttpStatus.BAD_REQUEST);
        }
        // Refused here, before anything is stored or sent: a number M-Pesa cannot use only
        // comes back as a failed payment the customer does not understand.
        String phone = PhoneUtil.toKenyanMobile(request.getPhone());
        if (phone == null) {
            throw new CodedApiException("INVALID_PHONE",
                    "That is not a mobile number. Enter the M-Pesa number like 0712345678.",
                    HttpStatus.BAD_REQUEST);
        }
        // A phone shows one M-Pesa prompt at a time. A second one sent while the first is
        // still on screen fails at once ("user cannot be reached") and reads as a broken phone.
        if (stkResendBlockSeconds > 0 && triggerPaymentRepository.existsUnansweredPromptFor(
                phone, BusinessTime.nowEat().minusSeconds(stkResendBlockSeconds))) {
            throw new CodedApiException("PROMPT_ALREADY_SENT",
                    "An M-Pesa prompt was already sent to this number. Enter the PIN on that phone, "
                            + "or cancel the prompt there and try again in a minute.",
                    HttpStatus.CONFLICT);
        }

        // Resolve MikroTik device — uses subnet matching for multi-device setups
        NetworkDevice device = resolveServingDevice(request.getRouterIdentity(), request.getClientIp());

        // Critic #9: tenant first, state second, and before any write below. The
        // router's company (else the portal-declared one) scopes the package, so an
        // anonymous caller sees 404 PACKAGE_NOT_FOUND for every out-of-tenant id and
        // cannot tell another tenant's inactive/unapproved/TV packages apart.
        String earlyCompany = device != null && device.getCompanyId() != null && !device.getCompanyId().isBlank()
                ? device.getCompanyId()
                : blankToNull(request.getCompanyId());
        // TV packages are sold on the TV portal (/api/v1/tv/payments/initiate), which binds the
        // TV's MAC; here a missing MAC is filled with the paying phone's, so TV time would land
        // on the phone.
        netPackageGuard.requireSellable(pkg, earlyCompany, NetPackageGuard.Product.HOTSPOT);

        // ── CNA SAFEGUARD: resolve the physical hardware MAC from the router ──
        // The router's `/ip/hotspot/host` table is the authoritative DHCP binding
        // between the client IP and its real MAC — durable even when the captive
        // portal lost the URL params. Applies only when the MAC is missing/zero.
        if (mac == null) {
            String clientIp = request.getClientIp();
            Optional<String> resolvedMac = resolvePhysicalMacFromRouter(device, clientIp);
            if (resolvedMac.isPresent()) {
                mac = resolvedMac.get();
                log.info("[CNA-Safeguard] Overwrote missing/zero MAC with physical MAC {} for IP {}",
                        mac, clientIp);
            } else {
                log.warn("[CNA-Safeguard] Could not resolve physical MAC from router for IP {}. "
                        + "Proceeding without a device-bound MAC; direct hotspot access may fail.",
                        clientIp);
            }
        }

        if (mac == null) {
            throw new ApiException(
                    "MAC address could not be determined. For TV packages please enter the device MAC.",
                    HttpStatus.BAD_REQUEST);
        }

        // One phone number may pay for several devices: each purchase is its own session, bound to
        // its own MAC. The package's maxDevices is how many devices share ONE purchase (RADIUS
        // Simultaneous-Use), not how many purchases one payer may hold.

        // Cancel stale PENDING sessions for this MAC
        sessionRepository.markPendingSessionsFailedForPhoneAndMac(phone, mac);

        long durationSeconds = resolveDurationSeconds(pkg);
        int durationHours = resolveDurationHoursFromSeconds(durationSeconds);
        String bandwidthProfile = resolveBandwidthProfile(pkg);

        if (!radiusOnlyMode) {
            ensureProfileExistsOnMikrotik(device, bandwidthProfile, pkg);
        }

        HotspotSession session = new HotspotSession();
        session.setDevice(device);
        session.setMacAddress(mac);
        session.setIpAddress(request.getClientIp());
        session.setClientPhone(phone);
        session.setPayerPhone(phone);
        session.setPackageId(pkg.getIdxno());
        session.setPackageName(pkg.getPackageName());
        session.setBandwidthProfile(bandwidthProfile);
        session.setDurationHours(durationHours);
        session.setSessionTimeout(durationSeconds);
        session.setConcurrentUserLimit(resolveConcurrentUserLimit(pkg));
        session.setAmountPaid(pkg.getPrice());
        session.setVoucherCode(generateUniqueVoucherCode());

        // Capture every resolution source independently FIRST.  We keep these
        // raw snapshots around so the diagnostic dump in the fail-closed branch
        // always prints the truth from each source — never the coalesced result.
        String rawDeviceCompany = device != null ? device.getCompanyId() : null;
        String rawDeviceStation = device != null ? device.getStationId() : null;
        String rawJwtCompany = null;
        String rawJwtStation = null;
        com.ikonex.ibs_api.security.jwt.UserPrincipal currentUser =
                com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (currentUser != null) {
            rawJwtCompany = currentUser.getCompanyId();
            rawJwtStation = currentUser.getStationId();
        }
        // Captive portal frontend tenant declaration — the public endpoint has no
        // JWT, iOS/Android CNA strips URL params, legacy DB rows carry NULL
        // company_ids.  The portal itself is the only source that ALWAYS knows.
        String requestedCompany = request.getCompanyId() != null && !request.getCompanyId().isBlank()
                ? request.getCompanyId().trim()
                : null;
        String pkgCompany = pkg.getCompanyId();

        // Coalesce station + company into the session-scoped values, preferring
        // the authoritative sources (known device, then JWT principal).
        String sessionStationId = rawDeviceStation != null ? rawDeviceStation : rawJwtStation;
        String sessionCompanyId = rawDeviceCompany != null && !rawDeviceCompany.isBlank()
                ? rawDeviceCompany
                : (rawJwtCompany != null && !rawJwtCompany.isBlank() ? rawJwtCompany : null);

        // Track-2 (P2) cross-tenant guard.  network_device.company_id is the
        // canonical source of tenant for the router the phone is actually
        // connected to.  If the captive portal sent a different tenant code we
        // must never silently coerce — that posts money into the wrong paybill.
        if (requestedCompany != null && rawDeviceCompany != null && !rawDeviceCompany.isBlank()
                && !requestedCompany.equalsIgnoreCase(rawDeviceCompany)) {
            log.error("[Hotspot] Tenant MISMATCH rejected — request.company_id='{}'"
                            + " vs device.company_id='{}' (device={}, clientIp={})."
                            + " The captive portal config is wrong for this router.",
                    requestedCompany, rawDeviceCompany,
                    device != null ? device.getName() : "?", request.getClientIp());
            throw new ApiException(
                    "Hotspot payment service is misconfigured: the captive portal reports company "
                            + requestedCompany + " but the connected router belongs to "
                            + rawDeviceCompany + ". Please contact support.",
                    HttpStatus.BAD_REQUEST);
        }

        // Fallback chain (strict authoritativeness order — do NOT reorder):
        //   1. network_device.company_id  (canonical — we know which router)
        //   2. JWT principal.company_id   (authenticated admin, rare on public)
        //   3. request.company_id         (captive portal frontend declaration)
        //   4. net_packages.company_id    (package tenancy, legacy-nullable)
        String resolvedVia = null;
        if (sessionCompanyId != null && !sessionCompanyId.isBlank()) {
            resolvedVia = rawDeviceCompany != null ? "network_device (" + (device != null ? device.getName() : "?") + ")" : "jwt_principal";
        } else if (requestedCompany != null) {
            sessionCompanyId = requestedCompany;
            resolvedVia = "request.company_id (captive-portal frontend)";
            log.info("[Hotspot] No device/JWT company context — using portal-declared company_id={}", sessionCompanyId);
        } else if (pkgCompany != null && !pkgCompany.isBlank()) {
            sessionCompanyId = pkgCompany;
            resolvedVia = "net_packages.company_id (package-scoped)";
            log.info("[Hotspot] No device/JWT/request company context — falling back to package.company_id={}", sessionCompanyId);
        }

        // Fail closed.  Dump the exact raw value from every source so the admin
        // sees in one line which is missing instead of triangulating.
        if (sessionCompanyId == null || sessionCompanyId.isBlank()) {
            String deviceName = device != null ? device.getName() : "(unresolved from ip=" + request.getClientIp() + ")";
            String diag = String.format(
                    "sources={device.company_id=%s, jwt.company_id=%s, request.company_id=%s, package.company_id=%s}"
                            + " | context={package_id=%d, package_name='%s', device='%s', client_ip=%s, mac=%s, phone=%s}",
                    rawDeviceCompany == null ? "(null)" : rawDeviceCompany,
                    rawJwtCompany == null ? "(public endpoint, no jwt)" : rawJwtCompany,
                    requestedCompany == null ? "(missing — captive portal MUST send this)" : requestedCompany,
                    pkgCompany == null ? "(null — unscoped legacy package)" : pkgCompany,
                    pkg.getIdxno(), pkg.getPackageName(), deviceName,
                    request.getClientIp(), request.getMacAddress(), request.getPhone());
            log.error("[Hotspot] Company resolution FAILED — all 4 sources exhausted. {}", diag);
            throw new ApiException(
                    "Hotspot payment service is not configured. "
                            + "Fix: the captive portal must send its tenant in the request 'companyId' field, "
                            + "OR the router row (network_device.company_id) must be set, "
                            + "OR the package row (net_packages.company_id) must be set. "
                            + "Diagnostic: " + diag,
                    HttpStatus.SERVICE_UNAVAILABLE);
        }
        log.info("[Hotspot] Company resolved via {} → company_id={}", resolvedVia, sessionCompanyId);
        // #17: a package from another tenant must never be sold on this router.
        netPackageGuard.requireCompany(pkg, sessionCompanyId);
        // a package switched off for this router is not sold on it
        if (packageRouterService != null) {
            packageRouterService.requireOfferedOn(pkg, device != null ? device.getId() : null);
        }
        // no new purchase on a router (or company) suspended for unpaid system fees
        if (feeSuspensionGuard != null) {
            feeSuspensionGuard.requireSalesAllowed(device != null ? device.getId() : null, sessionCompanyId);
        }
        // nor on a router the system has lost all contact with: the customer would pay and never connect
        if (routerContactGuard != null) {
            routerContactGuard.requireReachable(device != null ? device.getId() : null);
        }

        session.setStationId(sessionStationId);
        session.setCompanyId(sessionCompanyId);
        session.setSessionStatus("PENDING");
        session.setStartedAt(LocalDateTime.now());

        HotspotSession saved = sessionRepository.save(session);

        // Create TriggerPayment record so the callback can find and activate this session
        TriggerPayment payment = TriggerPayment.builder()
                .packageId(pkg.getIdxno().intValue())
                .customerNumber(phone)
                .paymentmode("mpesa")
                .issuccessfull(false)
                .status("INITIATING")
                .sessionId(saved.getId())
                .voucherCode(saved.getVoucherCode())
                .macAddress(mac)
                .companyId(sessionCompanyId)
                .stationId(parseLongOrNull(sessionStationId))
                .stationCode(sessionStationId)
                .routerId(device != null ? device.getId() : null)
                .build();
        payment = triggerPaymentRepository.save(payment);

        saveMacHistory(phone, mac,
                NetPackageGuard.productOf(pkg) == NetPackageGuard.Product.TV ? "TV Device" : null,
                pkg.getPackageCategory());

        log.info("[Hotspot] PENDING session — MAC: {}, phone: {}, package: {}, device: {}, hours: {}",
                mac, phone, pkg.getPackageName(), device != null ? device.getName() : "unresolved", durationHours);

        return new PreparedHotspotPayment(
                saved,
                payment.getId(),
                phone,
                pkg.getPrice().toBigInteger().toString(),
                "IBS_HOTSPOT_" + pkg.getIdxno(),
                "Hotspot Internet Access",
                sessionCompanyId
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public HotspotSession recordHotspotStkAccepted(UUID paymentId, StkPushResponseDto stkResponse) {
        TriggerPayment payment = triggerPaymentRepository.findById(paymentId)
                .orElseThrow(() -> new ApiException("Payment initiation record not found", HttpStatus.NOT_FOUND));

        // Targeted, status-guarded update -- not an entity save(). A whole-entity write here
        // reverts every column from the snapshot read above, so a settlement callback that
        // commits in between would have its status and issuccessfull rolled back while its
        // account_postings insert survived. That is precisely how a payment ends up with a
        // ledger posting but a PENDING_USER_PIN status.
        int updated = triggerPaymentRepository.markStkAcceptedIfInitiating(
                paymentId, stkResponse.getCheckoutRequestID(), BusinessTime.nowEat());
        if (updated == 0) {
            // The callback won the race and the payment already settled or failed. That is a
            // normal outcome, not an error: record the checkout id for audit and carry on.
            log.info("[Hotspot] STK accepted for payment {} but it already reached a terminal state; "
                    + "not overwriting it.", paymentId);
        }

        HotspotSession session = sessionRepository.findById(payment.getSessionId())
                .orElseThrow(() -> new ApiException("Hotspot session not found for payment", HttpStatus.NOT_FOUND));
        log.info("[Hotspot] STK push sent to {} with CheckoutRequestID {}",
                payment.getCustomerNumber(), stkResponse.getCheckoutRequestID());
        return session;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markHotspotPaymentInitiationFailed(UUID paymentId) {
        triggerPaymentRepository.findById(paymentId).ifPresent(payment -> {
            payment.setStatus("INITIATION_FAILED");
            triggerPaymentRepository.save(payment);
        });
    }

    public record PreparedHotspotPayment(
            HotspotSession session,
            UUID paymentId,
            String phone,
            String amount,
            String accountRef,
            String transactionDesc,
            String companyId
    ) {}

    // ── STEP 2: Activate session — called from M-Pesa callback ────────────
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<HotspotSession> activateSession(String payerPhone,
                                          String mpesaReference,
                                          BigDecimal amount) {
        return activateSession(payerPhone, mpesaReference, amount, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<HotspotSession> activateSession(String payerPhone,
                                          String mpesaReference,
                                          BigDecimal amount,
                                          UUID paymentId) {

        List<HotspotSession> pending = findPendingSessionsForPayment(payerPhone, paymentId);

        if (pending.isEmpty()) {
            log.warn("[Hotspot] No PENDING session for phone: {}", payerPhone);
            return Optional.empty();
        }

        HotspotSession session = pending.get(0);
        session.setSessionStatus("ACTIVE");
        session.setMpesaReference(mpesaReference);
        session.setAmountPaid(amount);
        session.setStartedAt(LocalDateTime.now());
        if (timezoneLogged.compareAndSet(false, true)) {
            log.info("[Hotspot] Business timezone for expiry calc: {}", EAT_ZONE);
        }
        long durationSeconds = session.getSessionTimeout() != null && session.getSessionTimeout() > 0
                ? session.getSessionTimeout()
                : (long) session.getDurationHours() * 3600L;
        session.setExpiresAt(LocalDateTime.now(EAT_ZONE).plusSeconds(durationSeconds));
        
        String voucherCode = session.getVoucherCode() != null && !session.getVoucherCode().isBlank()
                ? session.getVoucherCode()
                : generateUniqueVoucherCode();
        session.setVoucherCode(voucherCode);
        session.setConcurrentUserLimit(resolveConcurrentUserLimit(session));
        session.setVoucherType("PAID");
        session.setVoucherBatchId(paymentId != null ? "HOT-" + paymentId : "HOT-" + session.getId());
        session.setRedeemedAt(session.getStartedAt());
        if (paymentId != null) {
            session.setPaymentId(paymentId);
        }

        sessionRepository.save(session);

        syncHotspotVoucherToRadius(session);

        if (session.getIpAddress() != null && session.getMacAddress() != null
            && !session.getMacAddress().equals(session.getVoucherCode())) {
            // Only auto-login if we have a real MAC + real IP (payment flow).
            // Manual vouchers (macAddress == voucherCode) don't have a specific device to log in.
            connectToDevice(session.getDevice());
            try {
                loginHotspotUserByVoucher(session);
            } catch (Exception e) {
                log.warn("[Hotspot] Auto-login via voucher failed for session {}: {}", session.getId(), e.getMessage());
            } finally {
                mikrotikClient.disconnect();
            }
        }

        log.info("[Hotspot] ACTIVATED (RADIUS) — MAC: {}, voucher: {}, ref: {}, expires: {}, device: {}",
                session.getMacAddress(), voucherCode, mpesaReference,
                session.getExpiresAt(), getDeviceName(session));

        return Optional.of(session);
    }

    /**
     * Session activation + RADIUS rows + COMPLETED commit atomically: a payment is
     * never COMPLETED unless its radcheck/radreply rows committed with it. On any
     * failure the whole transaction rolls back — the caller records
     * PAID_PROVISIONING_FAILED via {@link #markHotspotPaymentProvisioningFailed}.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void provisionSettledPayment(UUID paymentId) {
        TriggerPayment payment = triggerPaymentRepository.findById(paymentId)
                .orElseThrow(() -> new ApiException("Hotspot payment not found: " + paymentId, HttpStatus.NOT_FOUND));
        if ("COMPLETED".equals(payment.getStatus())) {
            log.info("[Hotspot-Provisioning] paymentId={} already COMPLETED — skipping", paymentId);
            return;
        }
        if (payment.getSessionId() == null) {
            throw new ApiException("Hotspot payment has no linked session: " + paymentId, HttpStatus.BAD_REQUEST);
        }
        HotspotSession session = sessionRepository.findById(payment.getSessionId())
                .orElseThrow(() -> new ApiException("Linked hotspot session not found: " + payment.getSessionId(),
                        HttpStatus.NOT_FOUND));
        if ("REVOKED".equals(session.getSessionStatus())) {
            // Replaced by a compensation voucher — provisioning it now would grant access twice.
            log.info("[Hotspot-Provisioning] paymentId={} session {} was revoked (compensated) — skipping",
                    paymentId, session.getId());
            return;
        }
        if (session.getVoucherCode() == null || session.getVoucherCode().isBlank()) {
            session.setVoucherCode(generateUniqueVoucherCode());
        }
        session.setSessionStatus("ACTIVE");
        session.setMpesaReference(payment.getMpesaReceipt());
        if (payment.getAmount() != null) {
            session.setAmountPaid(payment.getAmount());
        }
        LocalDateTime paidAt = BusinessTime.nowEat();
        session.setStartedAt(paidAt);
        long durationSeconds = packageSeconds(session);
        if (validityFromFirstSignIn) {
            // Its time starts at its first sign-in, which must come within the package length and
            // at most firstSignInWindowMinutes; until then expires_at is that last moment.
            long waitSeconds = Math.min(durationSeconds, firstSignInWindowMinutes * 60L);
            session.setAwaitsFirstSignIn(true);
            session.setExpiresAt(waitStartFor(session, paidAt).plusSeconds(waitSeconds));
        } else {
            session.setExpiresAt(paidAt.plusSeconds(durationSeconds));
        }
        session.setConcurrentUserLimit(resolveConcurrentUserLimit(session));
        session.setVoucherType("PAID");
        session.setVoucherBatchId("HOT-" + payment.getId());
        session.setRedeemedAt(session.getStartedAt());
        session.setPaymentId(payment.getId());
        sessionRepository.save(session);

        syncHotspotVoucherToRadius(session);
        // the purchase SMS: this is the path every settled M-Pesa purchase takes (activateSession is not)
        queuePurchaseSmsAfterCommit(session, payment.getMpesaReceipt(), payment.getId());

        if (session.getIpAddress() != null && session.getMacAddress() != null
                && !session.getMacAddress().equals(session.getVoucherCode())) {
            loginAfterCommit(session);
        }

        payment.setVoucherCode(session.getVoucherCode());
        payment.setStatus("COMPLETED");
        payment.setIssuccessfull(true);
        triggerPaymentRepository.save(payment);
        log.info("[Hotspot-Provisioning] COMPLETED paymentId={} sessionId={} voucher={}",
                paymentId, session.getId(), session.getVoucherCode());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markHotspotPaymentProvisioningFailed(UUID paymentId) {
        triggerPaymentRepository.findById(paymentId)
                .filter(payment -> !"COMPLETED".equals(payment.getStatus()))
                .ifPresent(payment -> {
                    payment.setStatus("PAID_PROVISIONING_FAILED");
                    payment.setIssuccessfull(true);
                    triggerPaymentRepository.save(payment);
                });
    }

    /**
     * The router's /ip/hotspot/active/login immediately fires an Access-Request, and
     * FreeRADIUS reads radcheck on its own connection — so the login must wait until
     * the radcheck rows are committed, or FreeRADIUS answers Access-Reject.
     */
    private void loginAfterCommit(HotspotSession session) {
        Hibernate.initialize(session.getDevice());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    queueVoucherLogin(session);
                }
            });
        } else {
            queueVoucherLogin(session);
        }
    }

    /**
     * When a new purchase's wait for its first sign-in starts. Normally at payment. A device still
     * running another purchase stays signed in on that purchase's login, so the new one cannot
     * see a first sign-in until that one ends and the device signs back in by MAC: it waits from
     * then. Without this, a customer who paid again while online (a top-up, or a second payment
     * because the first looked slow) lost the new package at its deadline while still connected
     * (production, 10-11 Nov 2026: 21 purchases).
     */
    private LocalDateTime waitStartFor(HotspotSession session, LocalDateTime paidAt) {
        String mac = session.getMacAddress();
        if (mac == null || mac.isBlank() || mac.equals(session.getVoucherCode())) {
            return paidAt; // not tied to a device yet
        }
        return sessionRepository.findActiveSessionsByMacAddress(mac).stream()
                .filter(other -> !other.getId().equals(session.getId()))
                .map(HotspotSessionService::radiusEndOf)
                .filter(end -> end != null && end.isAfter(paidAt))
                .max(LocalDateTime::compareTo)
                .orElse(paidAt);
    }

    private static final java.time.format.DateTimeFormatter SMS_EXPIRY =
            java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm");

    /**
     * One SMS per M-Pesa purchase: the code, when it ends, and how to get back online with the
     * M-Pesa code when the phone's Wi-Fi address changes. Queued only once the purchase is
     * committed; a retried activation does not send it again (dedupe key per payment).
     */
    void queuePurchaseSmsAfterCommit(HotspotSession session, String mpesaReference, UUID paymentId) {
        if (!purchaseSmsEnabled || smsService == null || mpesaReference == null || mpesaReference.isBlank()
                || session.getExpiresAt() == null) {
            return;
        }
        // a package waiting for its first sign-in starts then; say until when it can be started
        String validity = Boolean.TRUE.equals(session.getAwaitsFirstSignIn())
                ? ", starts when you connect (by " + session.getExpiresAt().format(SMS_EXPIRY) + ")"
                : ", valid to " + session.getExpiresAt().format(SMS_EXPIRY);
        String text = "Wi-Fi code " + session.getVoucherCode() + validity
                + ". Cut off? On the Wi-Fi page tap Already paid? and enter your phone and M-Pesa code "
                + mpesaReference + ".";
        com.ikonex.ibs_api.customer.service.SmsService.SmsRequest request =
                new com.ikonex.ibs_api.customer.service.SmsService.SmsRequest(session.getPayerPhone(), text,
                        "HOTSPOT_PURCHASE", session.getCompanyId(), null,
                        "hotspot-code:" + (paymentId != null ? paymentId : session.getId()));
        Runnable queue = () -> {
            try {
                smsService.enqueue(request);
            } catch (RuntimeException e) {
                log.warn("[Hotspot] Purchase SMS not queued for session {}: {}", session.getId(), e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    queue.run();
                }
            });
        } else {
            queue.run();
        }
    }

    /** The router login runs after the caller has answered, for the session's company. */
    void queueVoucherLogin(HotspotSession session) {
        hotspotLoginExecutor.submit(TenantTaskDecorator.forCompany(
                session.getCompanyId(), "job:hotspot-auto-login", () -> loginHotspotUserByVoucher(session)));
    }

    /** Largest batch one request may mint (same ceiling as the finance batch path). */
    public static final int MAX_VOUCHERS_PER_BATCH = 500;

    /** payer/client phone stamped on minted (not purchased) vouchers; the MINTED discriminator. */
    public static final String MANUAL_PHONE = "MANUAL";
    public static final String TV_VOUCHER_ON_HOTSPOT = "TV_VOUCHER_USE_TV_SETUP";

    public static final String COMPANY_CONTEXT_REQUIRED = "COMPANY_CONTEXT_REQUIRED";
    public static final String NO_ROUTER_IN_SCOPE = "NO_ROUTER_IN_SCOPE";

    /**
     * Result of {@link #createManualVouchers(ManualVoucherRequest, String)}.
     * {@code replayed == true} means an Idempotency-Key matched an earlier request
     * and {@code sessions} are the rows that request minted (nothing new was written).
     */
    public record VoucherMintResult(String voucherBatchId, List<HotspotSession> sessions, boolean replayed) {
    }

    /**
     * POST /api/v1/hotspot/vouchers/create: non-revenue stock only (DEMO, MIGRATION).
     * Sold vouchers must be minted through /finance/voucher-batches, which posts the
     * sale; minting PAID stock here would put vouchers in circulation with no revenue
     * on the books. Tenant comes from the caller's JWT (SYSADMIN: request companyId or
     * selected tenant context), never trusted from the body for other roles. Optional
     * Idempotency-Key replays the original batch.
     */
    @Transactional
    public VoucherMintResult createManualVouchers(ManualVoucherRequest request, String idempotencyKey) {
        validateMintRequest(request, null);
        String voucherType = normalizeVoucherType(request.getVoucherType());
        if ("PAID".equals(voucherType)) {
            throw new ApiException("Sold vouchers must be minted as a finance voucher batch "
                    + "(/api/v1/finance/voucher-batches) so the sale is recorded. "
                    + "Use voucherType DEMO or MIGRATION here.", HttpStatus.BAD_REQUEST);
        }
        MintScope scope = resolveMintScope(request.getCompanyId(), request.getStationId(), request.getDeviceId());
        // free vouchers would be a way round the cut-off; compensation for an outage is not minted here
        if (feeSuspensionGuard != null) {
            feeSuspensionGuard.requireStaffSaleAllowed(request.getDeviceId(), scope.companyId());
        }

        Optional<String> key = voucherIdempotencyService.normalizeKey(idempotencyKey);
        VoucherIdempotencyService.Claim claim = null;
        if (key.isPresent()) {
            String requestHash = VoucherIdempotencyService.hash(
                    request.getPackageId(), request.getCount(), scope.companyId(), scope.stationId(), voucherType,
                    NetPackageGuard.priceKey(request.getExpectedUnitPrice()), request.getDeviceId(),
                    request.getPrefix(), request.getCodeLength());
            claim = voucherIdempotencyService.claim(scope.companyId(),
                    VoucherIdempotencyService.ENDPOINT_HOTSPOT_CREATE, key.get(), requestHash);
            if (claim.replay()) {
                String batchId = claim.row().getSessionBatchId();
                return new VoucherMintResult(batchId,
                        sessionRepository.findByVoucherBatchIdAndCompanyIdOrderByIdAsc(batchId, scope.companyId()),
                        true);
            }
        }

        boolean customCodes = (request.getPrefix() != null && !request.getPrefix().isBlank())
                || request.getCodeLength() != null;
        List<String> codes = customCodes
                ? generateVoucherCodes(request.getCount(), request.getPrefix(),
                        request.getCodeLength() != null ? request.getCodeLength() : 8)
                : null;
        List<HotspotSession> created = mintVouchers(request, codes, scope, voucherType);
        String batchId = created.isEmpty() ? null : created.get(0).getVoucherBatchId();
        if (claim != null) {
            voucherIdempotencyService.complete(claim.row(), batchId, null);
        }
        return new VoucherMintResult(batchId, created, false);
    }

    /**
     * Mint vouchers from caller-supplied codes (finance voucher-batch path).
     * The codes flow through the exact same session + RADIUS sync loop as the
     * hotspot generator — minted codes are real {@code hotspot_session}
     * rows, so activation, statistics, export and print work unchanged.
     * Count mismatch is rejected before any row is written. Runs inside the
     * finance batch transaction, which owns idempotency for that endpoint.
     */
    public List<HotspotSession> createManualVouchers(ManualVoucherRequest request, List<String> codes) {
        validateMintRequest(request, codes);
        MintScope scope = resolveMintScope(request.getCompanyId(), request.getStationId(), request.getDeviceId());
        return mintVouchers(request, codes, scope, normalizeVoucherType(request.getVoucherType()));
    }

    private void validateMintRequest(ManualVoucherRequest request, List<String> codes) {
        if (request.getPackageId() == null) {
            throw new ApiException("Package ID is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getCount() == null || request.getCount() < 1) {
            throw new ApiException("Voucher count must be at least 1", HttpStatus.BAD_REQUEST);
        }
        if (request.getCount() > MAX_VOUCHERS_PER_BATCH) {
            throw new ApiException("Voucher count must be at most " + MAX_VOUCHERS_PER_BATCH, HttpStatus.BAD_REQUEST);
        }
        if (codes != null && codes.size() != request.getCount()) {
            throw new ApiException("Voucher code count does not match requested quantity", HttpStatus.BAD_REQUEST);
        }
    }

    /**
     * Voucher expiry semantics (#12): a minted voucher's validity clock starts at
     * first redemption, not at printing. Unsold stock has startedAt and expiresAt
     * null (the expiry sweep never kills it on the shelf) and no RADIUS rows;
     * activateVoucher binds it to a device and sets startedAt/expiresAt. A deviceId
     * locks redemption to that router.
     */
    private List<HotspotSession> mintVouchers(ManualVoucherRequest request, List<String> codes,
                                              MintScope scope, String voucherType) {
        // #12/#17: a HOTSPOT or TV package owned by the caller's tenant, active + approved.
        // A TV voucher is redeemed through TvVoucherService, never by activateVoucher.
        NetPackage pkg = netPackageGuard.requireSellable(request.getPackageId(), scope.companyId(),
                NetPackageGuard.Product.HOTSPOT, NetPackageGuard.Product.TV);
        netPackageGuard.requireUnitPrice(pkg, request.getExpectedUnitPrice());

        long durationSeconds = resolveDurationSeconds(pkg);
        int durationHours = resolveDurationHoursFromSeconds(durationSeconds);
        String bandwidthProfile = resolveBandwidthProfile(pkg);
        Integer concurrentUserLimit = resolveConcurrentUserLimit(pkg);
        NetworkDevice device = resolveManualVoucherDevice(scope.companyId(), scope.stationId(), request.getDeviceId());
        // stock is only made for a router the package is sold on; redemption is never refused for it
        if (packageRouterService != null) {
            packageRouterService.requireMintableOn(pkg, device, request.getDeviceId() != null);
        }
        String stationId = scope.stationId() != null ? scope.stationId() : device.getStationId();
        LocalDateTime now = BusinessTime.nowEat();
        String batchId = generateVoucherBatchId();

        warnIfHotspotRadiusMissing(device);

        List<HotspotSession> created = new ArrayList<>(request.getCount());
        for (int i = 0; i < request.getCount(); i++) {
            String voucherCode = codes != null ? codes.get(i) : generateUniqueVoucherCode();
            HotspotSession session = new HotspotSession();
            session.setDevice(device);
            session.setMacAddress(voucherCode);
            session.setClientPhone(MANUAL_PHONE);
            session.setPayerPhone(MANUAL_PHONE);
            session.setPackageId(pkg.getIdxno());
            session.setPackageName(pkg.getPackageName());
            session.setBandwidthProfile(bandwidthProfile);
            session.setDurationHours(durationHours);
            session.setSessionTimeout(durationSeconds);
            session.setConcurrentUserLimit(concurrentUserLimit);
            session.setAmountPaid(pkg.getPrice());
            // Validity starts at first redemption, not at printing: an unsold voucher
            // has no start/expiry (so the expiry sweep never kills stock on the shelf)
            // and no RADIUS rows (so the code grants nothing until activateVoucher
            // binds it to a device and writes time-bounded rows).
            session.setSessionStatus("ACTIVE");
            session.setStartedAt(null);
            session.setExpiresAt(null);
            session.setCreatedAt(now);
            session.setVoucherCode(voucherCode);
            session.setVoucherBatchId(batchId);
            session.setVoucherType(voucherType);
            session.setDeviceLocked(request.getDeviceId() != null);
            session.setStationId(stationId);
            session.setCompanyId(scope.companyId());

            created.add(sessionRepository.save(session));
        }

        log.info("[Hotspot] Created manual voucher batch — batchId: {}, count: {}, package: {}, voucherType: {}, company: {}, router: {}",
                batchId, created.size(), pkg.getPackageName(), voucherType, scope.companyId(), device.getName());
        return created;
    }

    // ── Activate a voucher from the captive portal ───────────────────────
    @Transactional
    public HotspotSession activateVoucher(String voucherCode, String macAddress, String clientIp) {
        return activateVoucher(voucherCode, macAddress, clientIp, null);
    }

    @Transactional
    public HotspotSession activateVoucher(String voucherCode, String macAddress, String clientIp,
                                          String routerIdentity) {
        String code = voucherCode == null ? null : voucherCode.trim().toUpperCase();
        if (code == null || code.isBlank()) {
            throw new ApiException("Voucher code is required.", HttpStatus.BAD_REQUEST);
        }

        HotspotSession session = sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(code)
                .orElseThrow(() -> new ApiException("Invalid or expired voucher code.", HttpStatus.NOT_FOUND));

        // Revocation gate — never resurrect an admin-disconnected, failed, or revoked voucher.
        String status = session.getSessionStatus() != null ? session.getSessionStatus().toUpperCase() : "";
        if ("DISCONNECTED".equals(status) || "FAILED".equals(status)
                || "EXPIRED".equals(status) || "REVOKED".equals(status)) {
            log.warn("[Hotspot] Activation attempted for disabled/revoked voucher — code: {}", code);
            throw new ApiException("This voucher has been disabled or revoked.", HttpStatus.GONE);
        }

        if ("PAUSED".equals(status)) {
            // paused by customer care: only a person resumes it, with the time it had left
            throw new ApiException("This package is paused. Please contact customer care to resume it.",
                    HttpStatus.CONFLICT);
        }

        if (session.getExpiresAt() != null && session.getExpiresAt().isBefore(BusinessTime.nowEat())) {
            throw new ApiException("This voucher has already expired.", HttpStatus.GONE);
        }

        // A TV voucher would bind the redeeming phone, not the TV: it is redeemed for a TV's MAC instead.
        if (session.getPackageId() != null && netPackageRepository.findById(session.getPackageId())
                .map(NetPackageGuard::productOf).orElse(null) == NetPackageGuard.Product.TV) {
            throw new CodedApiException(TV_VOUCHER_ON_HOTSPOT,
                    "This is a TV voucher. Choose \"TV & Streaming device\", enter your TV's details, "
                            + "then enter the voucher there.", HttpStatus.CONFLICT);
        }

        // The router the customer is standing on — not the one picked at minting —
        // receives the auto-login, and it must belong to the voucher's company.
        NetworkDevice servingDevice = resolveVoucherServingDevice(session, routerIdentity, clientIp);
        if (servingDevice != null) {
            session.setDevice(servingDevice);
        }

        String macToBind = resolveMacToBind(session.getDevice(), macAddress, clientIp);

        // First redemption binds the voucher to this device. A code already bound to another
        // device moves to this one: its holder is the owner, and a phone's private Wi-Fi address
        // changes (another router's network, a rotating address). One device per purchase.
        String existingMac = session.getMacAddress();
        boolean isManualVoucherSentinel = isUnboundVoucherSentinel(existingMac, session.getVoucherCode());
        if (isManualVoucherSentinel) {
            session.setMacAddress(macToBind);
            if (session.getRedeemedAt() == null) {
                session.setRedeemedAt(BusinessTime.nowEat());
            }
        } else {
            if (!existingMac.equalsIgnoreCase(macToBind)) {
                moveToDevice(session, macToBind);
            }
            if (session.getRedeemedAt() == null) {
                session.setRedeemedAt(session.getStartedAt() != null ? session.getStartedAt() : BusinessTime.nowEat());
            }
        }

        // First redemption starts the validity clock; re-activation by the bound
        // device (reconnect) keeps the original expiry.
        if (session.getExpiresAt() == null) {
            LocalDateTime now = BusinessTime.nowEat();
            long durationSeconds = session.getSessionTimeout() != null && session.getSessionTimeout() > 0
                    ? session.getSessionTimeout()
                    : (long) (session.getDurationHours() != null ? session.getDurationHours() : 1) * 3600L;
            session.setStartedAt(now);
            session.setExpiresAt(now.plusSeconds(durationSeconds));
        }

        warnIfHotspotRadiusMissing(session.getDevice());
        syncHotspotVoucherToRadius(session, macToBind);

        if (!"ACTIVE".equals(status)) {
            session.setSessionStatus("ACTIVE");
        }
        if (clientIp != null && !clientIp.isBlank()) {
            session.setIpAddress(clientIp);
        }
        sessionRepository.save(session);

        loginAfterCommit(session);

        log.info("[Hotspot] Voucher activated — code: {}, MAC: {}", code, macToBind);
        return session;
    }

    /**
     * "Already paid?": a customer whose phone is no longer signed in (its private Wi-Fi address
     * changed, or the sign-in cookie was lost) gets their purchase back with the phone number
     * that paid and the M-Pesa code from their SMS. The session moves to the device in front of
     * the portal: one device per purchase. Wrong codes count against the phone number
     * ({@link ReconnectAttemptLimiter}); every refusal for a code that is not this number's paid
     * purchase on this network reads the same, so nothing is learnt about other customers.
     */
    @Transactional
    public HotspotSession reconnectByReceipt(String phoneInput, String receiptInput, String macAddress, String clientIp) {
        String phone = PhoneUtil.toKenyanMobile(phoneInput);
        if (phone == null) {
            throw new CodedApiException("INVALID_PHONE",
                    "That is not a mobile number. Enter the M-Pesa number like 0712345678.", HttpStatus.BAD_REQUEST);
        }
        String receipt = receiptInput == null ? "" : receiptInput.replaceAll("\\s", "").toUpperCase();
        if (!receipt.matches("^[A-Z0-9]{8,12}$")) {
            throw new CodedApiException("INVALID_RECEIPT",
                    "Enter the M-Pesa code from your payment SMS, for example UK3PC0ENZQ.", HttpStatus.BAD_REQUEST);
        }
        if (reconnectAttemptLimiter != null) {
            reconnectAttemptLimiter.requireAllowed(phone);
        }

        // the portal request is bound to the router's company: another company's payment is not found
        Optional<HotspotSession> found = triggerPaymentRepository.findByMpesaReceipt(receipt)
                .filter(payment -> Boolean.TRUE.equals(payment.getIssuccessfull()))
                .filter(payment -> samePhone(phone, payment.getCustomerNumber()))
                .flatMap(payment -> (payment.getSessionId() != null
                        ? sessionRepository.findById(payment.getSessionId())
                        : Optional.<HotspotSession>empty())
                        .or(() -> sessionRepository.findFirstByPaymentIdAndVoucherType(payment.getId(), "PAID")));
        if (found.isEmpty()) {
            if (reconnectAttemptLimiter != null) {
                reconnectAttemptLimiter.failed(phone);
            }
            log.info("[Hotspot] Already-paid reconnect refused: no paid purchase {} for {}", receipt, phone);
            throw new CodedApiException("PURCHASE_NOT_FOUND",
                    "We could not find a paid package for that phone number and M-Pesa code on this Wi-Fi. "
                            + "Check the code in your M-Pesa SMS and the number that paid.", HttpStatus.NOT_FOUND);
        }
        HotspotSession session = found.get();
        String status = session.getSessionStatus() == null ? "" : session.getSessionStatus().toUpperCase();
        switch (status) {
            case "PAUSED" -> throw new ApiException("This package is paused. Please contact customer care to resume it.",
                    HttpStatus.CONFLICT);
            case "REVOKED" -> throw new ApiException("This payment was replaced by a voucher from customer care. "
                    + "Enter that voucher code under Activate Voucher.", HttpStatus.GONE);
            case "PENDING", "FAILED" -> throw new ApiException("We received this payment but the package is not ready "
                    + "yet. Please try again in a minute, or contact customer care.", HttpStatus.CONFLICT);
            case "DISCONNECTED" -> throw new ApiException("This package was stopped by customer care. "
                    + "Please contact them.", HttpStatus.GONE);
            default -> { }
        }
        if ("EXPIRED".equals(status) || session.getExpiresAt() == null
                || !session.getExpiresAt().isAfter(BusinessTime.nowEat())) {
            throw new ApiException("This package has ended. Please buy a new one.", HttpStatus.GONE);
        }

        NetworkDevice servingDevice = resolveVoucherServingDevice(session, null, clientIp);
        if (servingDevice != null) {
            session.setDevice(servingDevice);
        }
        String macToBind = resolveMacToBind(session.getDevice(), macAddress, clientIp);
        if (!macToBind.equalsIgnoreCase(session.getMacAddress())) {
            moveToDevice(session, macToBind);
        }
        if (clientIp != null && !clientIp.isBlank()) {
            session.setIpAddress(clientIp);
        }
        // the login carries the current end time, which an outage credit may have moved
        syncHotspotVoucherToRadius(session, macToBind);
        sessionRepository.save(session);
        saveMacHistory(phone, macToBind, null, null);
        loginAfterCommit(session);
        log.info("[Hotspot] Already-paid reconnect: receipt {} session {} now on MAC {}", receipt, session.getId(), macToBind);
        return session;
    }

    /** Phone numbers compared on their last nine digits (07..., 2547..., +2547...). */
    private static boolean samePhone(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        String x = a.replaceAll("\\D", "");
        String y = b.replaceAll("\\D", "");
        return x.length() >= 9 && y.length() >= 9 && x.substring(x.length() - 9).equals(y.substring(y.length() - 9));
    }

    /** The device's MAC: the one the portal sent, else the one the router sees at the device's address. */
    private String resolveMacToBind(NetworkDevice device, String macAddress, String clientIp) {
        String mac = null;
        if (macAddress != null && !macAddress.isBlank() && !ZERO_MAC_ADDRESS.equals(macAddress.trim())) {
            try {
                mac = MacUtils.normalize(macAddress);
            } catch (IllegalArgumentException e) {
                throw new ApiException("Invalid MAC address format.", HttpStatus.BAD_REQUEST);
            }
        }
        if ((mac == null || ZERO_MAC_ADDRESS.equals(mac)) && clientIp != null && !clientIp.isBlank()) {
            mac = resolvePhysicalMacFromRouter(device, clientIp).orElse(null);
            if (mac != null) {
                log.info("[Hotspot] Recovered MAC {} from router for IP {}", mac, clientIp);
            }
        }
        if (mac == null) {
            throw new ApiException(
                    "Unable to verify physical device MAC. Please ensure you are connected to the hotspot Wi-Fi network.",
                    HttpStatus.BAD_REQUEST);
        }
        return mac;
    }

    /**
     * Moves a purchase to another device: one device per purchase. The previous device's MAC
     * login is removed (unless another running purchase of that device still needs it) and the
     * device is signed out of the router. A package shared by several devices
     * (concurrent_user_limit above 1) keeps the previous device and adds this one.
     */
    void moveToDevice(HotspotSession session, String newMac) {
        String oldMac = session.getMacAddress();
        boolean shared = session.getConcurrentUserLimit() != null && session.getConcurrentUserLimit() > 1;
        if (oldMac != null && !oldMac.equalsIgnoreCase(newMac) && !shared) {
            hotspotRadiusService.deleteHotspotUser(null, oldMac, null);
            sessionRepository.findFirstByMacAddressAndSessionStatusAndExpiresAtAfterOrderByExpiresAtDesc(
                            oldMac, "ACTIVE", BusinessTime.nowEat())
                    .filter(other -> !other.getId().equals(session.getId()))
                    .ifPresent(this::syncHotspotVoucherToRadius);
            signOutAfterCommit(session, oldMac);
            log.info("[Hotspot] Session {} moved from MAC {} to {}", session.getId(), oldMac, newMac);
        }
        session.setMacAddress(newMac);
    }

    /**
     * Staff correct the device a purchase is tied to (the wrong one was picked at payment), or
     * remove it ({@code newMac} null). The wrong device loses its MAC login, unless another
     * running purchase of that device still needs it, and is signed off the router; the right
     * one gets the login and is signed in on the router. Removing leaves the purchase unbound:
     * entering its code on the right device binds it there. Unlike a customer's own move this
     * also applies to packages shared by several devices: the address was wrong.
     */
    public void correctDevice(HotspotSession session, String newMac) {
        String oldMac = session.getMacAddress();
        boolean wasBound = !isUnboundVoucherSentinel(oldMac, session.getVoucherCode());
        if (wasBound && (newMac == null || !oldMac.equalsIgnoreCase(newMac))) {
            Optional<HotspotSession> sameDevice = sessionRepository
                    .findFirstByMacAddressAndSessionStatusAndExpiresAtAfterOrderByExpiresAtDesc(oldMac, "ACTIVE", BusinessTime.nowEat())
                    .filter(other -> !other.getId().equals(session.getId()));
            hotspotRadiusService.deleteHotspotUser(null, oldMac, null);
            if (sameDevice.isPresent()) {
                syncHotspotVoucherToRadius(sameDevice.get());
            } else {
                signOutAfterCommit(session, oldMac);
            }
        }
        session.setMacAddress(newMac != null ? newMac : session.getVoucherCode());
        sessionRepository.save(session);
        boolean running = "ACTIVE".equals(session.getSessionStatus()) && session.getExpiresAt() != null
                && session.getExpiresAt().isAfter(BusinessTime.nowEat());
        if (running) {
            syncHotspotVoucherToRadius(session);
            Long routerId = session.getDevice() == null ? null : session.getDevice().getId();
            if (newMac != null && routerId != null) {
                Runnable signIn = () -> hotspotLoginExecutor.submit(TenantTaskDecorator.forCompany(
                        session.getCompanyId(), "job:hotspot-device-corrected", () -> retryMacLogin(routerId, newMac)));
                if (TransactionSynchronizationManager.isSynchronizationActive()) {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            signIn.run();
                        }
                    });
                } else {
                    signIn.run();
                }
            }
        }
        log.info("[Hotspot] Session {} device corrected from {} to {}", session.getId(), oldMac,
                newMac == null ? "(none)" : newMac);
    }

    /** Drops the previous device's active login on the router once the move is committed. */
    private void signOutAfterCommit(HotspotSession session, String mac) {
        Long routerId = session.getDevice() == null ? null : session.getDevice().getId();
        if (routerId == null) {
            return;
        }
        Runnable signOut = () -> hotspotLoginExecutor.submit(TenantTaskDecorator.forCompany(
                session.getCompanyId(), "job:hotspot-move-sign-out", () -> removeActiveByMac(routerId, mac)));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    signOut.run();
                }
            });
        } else {
            signOut.run();
        }
    }

    /**
     * Router serving a voucher redemption. Falls back to the minting device only
     * when the serving router cannot be identified (e.g. no routerIdentity on a
     * multi-router deployment). A router of another company is refused: it would
     * hand out one tenant's paid voucher on another tenant's network.
     */
    private NetworkDevice resolveVoucherServingDevice(HotspotSession session, String routerIdentity, String clientIp) {
        NetworkDevice serving;
        try {
            serving = resolveServingDevice(routerIdentity, clientIp);
        } catch (ApiException e) {
            log.warn("[Hotspot] Voucher {} redemption: serving router unresolved — keeping minting device {}",
                    session.getVoucherCode(), getDeviceName(session));
            return null;
        }
        String voucherCompany = session.getCompanyId();
        if (voucherCompany != null && !voucherCompany.isBlank()
                && serving.getCompanyId() != null && !voucherCompany.equalsIgnoreCase(serving.getCompanyId())) {
            log.warn("[Hotspot] Cross-tenant voucher redemption refused — voucher {} (company {}) on router {} (company {})",
                    session.getVoucherCode(), voucherCompany, serving.getName(), serving.getCompanyId());
            throw new ApiException("This voucher is not valid on this Wi-Fi network.", HttpStatus.FORBIDDEN);
        }
        if (Boolean.TRUE.equals(session.getDeviceLocked()) && session.getDevice() != null
                && !session.getDevice().getId().equals(serving.getId())) {
            log.warn("[Hotspot] Router-locked voucher {} (router {}) refused on router {}",
                    session.getVoucherCode(), session.getDevice().getName(), serving.getName());
            throw new ApiException("This voucher is only valid at the site where it was issued.", HttpStatus.FORBIDDEN);
        }
        return serving;
    }

    /**
     * Re-instates a settled M-Pesa purchase as a voucher — for a customer who paid
     * but never got (or lost) connectivity. The sale was already posted to the GL
     * at settlement, so nothing is posted here: the voucher is linked to the
     * original payment through payment_id instead. The original session is revoked
     * (RADIUS rows removed, device kicked) so the same payment never grants access
     * twice, and the provisioning retry sweep skips it from now on. Idempotent: a
     * second call returns the voucher already issued for the payment.
     */
    @Transactional
    public HotspotSession issueCompensationVoucher(UUID paymentId) {
        TriggerPayment payment = triggerPaymentRepository.findById(paymentId)
                .orElseThrow(() -> new ApiException("Payment not found: " + paymentId, HttpStatus.NOT_FOUND));
        if (!Boolean.TRUE.equals(payment.getIssuccessfull())) {
            throw new ApiException("Only settled payments can be compensated (status " + payment.getStatus() + ")",
                    HttpStatus.BAD_REQUEST);
        }
        assertOperatorOwnsCompany(payment.getCompanyId());

        Optional<HotspotSession> existing = sessionRepository.findFirstByPaymentIdAndVoucherType(paymentId, "COMPENSATION");
        if (existing.isPresent()) {
            return existing.get();
        }

        NetPackage pkg = Optional.ofNullable(payment.getPackageId())
                .flatMap(id -> netPackageRepository.findById(id.longValue()))
                .orElseThrow(() -> new ApiException("Package of payment " + paymentId + " no longer exists",
                        HttpStatus.CONFLICT));

        HotspotSession original = payment.getSessionId() == null ? null
                : sessionRepository.findById(payment.getSessionId()).orElse(null);
        NetworkDevice device = original != null && original.getDevice() != null ? original.getDevice()
                : Optional.ofNullable(payment.getRouterId()).flatMap(deviceRepository::findById)
                        .orElseThrow(() -> new ApiException("Payment " + paymentId + " has no router to issue against",
                                HttpStatus.CONFLICT));

        if (original != null && !"REVOKED".equals(original.getSessionStatus())) {
            original.setSessionStatus("REVOKED");
            original.setEndedAt(BusinessTime.nowEat());
            sessionRepository.save(original);
            if (original.getVoucherCode() != null) {
                hotspotRadiusService.deleteHotspotUser(original.getVoucherCode(), original.getMacAddress(),
                        original.getClientPhone());
            }
            queueMikrotikUserRemoval(original);
        }

        long durationSeconds = resolveDurationSeconds(pkg);
        String code = generateUniqueVoucherCode();
        HotspotSession voucher = new HotspotSession();
        voucher.setDevice(device);
        voucher.setMacAddress(code); // unbound until redeemed
        voucher.setClientPhone(payment.getCustomerNumber());
        voucher.setPayerPhone(payment.getCustomerNumber());
        voucher.setPackageId(pkg.getIdxno());
        voucher.setPackageName(pkg.getPackageName());
        voucher.setBandwidthProfile(resolveBandwidthProfile(pkg));
        voucher.setDurationHours(resolveDurationHoursFromSeconds(durationSeconds));
        voucher.setSessionTimeout(durationSeconds);
        voucher.setConcurrentUserLimit(resolveConcurrentUserLimit(pkg));
        voucher.setAmountPaid(payment.getAmount() != null ? payment.getAmount() : pkg.getPrice());
        voucher.setMpesaReference(payment.getMpesaReceipt());
        voucher.setSessionStatus("ACTIVE");
        voucher.setStartedAt(null);
        voucher.setExpiresAt(null);
        voucher.setVoucherCode(code);
        voucher.setVoucherType("COMPENSATION");
        voucher.setVoucherBatchId("COMP-" + paymentId);
        voucher.setPaymentId(paymentId);
        voucher.setDeviceLocked(false);
        voucher.setCompanyId(payment.getCompanyId());
        voucher.setStationId(payment.getStationCode() != null ? payment.getStationCode()
                : original != null ? original.getStationId() : device.getStationId());
        HotspotSession saved = sessionRepository.save(voucher);

        log.info("[Hotspot] Compensation voucher {} issued for payment {} (receipt {}, original session {})",
                code, paymentId, payment.getMpesaReceipt(), original != null ? original.getId() : null);
        return saved;
    }

    /** Operators identify the purchase by payment id or by the receipt on the customer's SMS. */
    @Transactional(readOnly = true)
    public UUID resolveCompensablePaymentId(UUID paymentId, String mpesaReceipt) {
        if (paymentId != null) {
            return paymentId;
        }
        if (mpesaReceipt == null || mpesaReceipt.isBlank()) {
            throw new ApiException("paymentId or mpesaReceipt is required", HttpStatus.BAD_REQUEST);
        }
        return triggerPaymentRepository.findByTransactionIdentifiers(null, mpesaReceipt.trim().toUpperCase())
                .map(TriggerPayment::getId)
                .orElseThrow(() -> new ApiException("No hotspot payment with M-Pesa receipt "
                        + mpesaReceipt.trim().toUpperCase(), HttpStatus.NOT_FOUND));
    }

    /**
     * A SYSADMIN acts on any company, or only on the selected one; everyone else only on
     * their own. Work with no signed-in user (scheduled jobs) acts on the company it is
     * bound to. Same rule as {@code platform.tenancy.CompanyAccess}, kept static here
     * because this class is also built by hand in tests.
     */
    private void assertOperatorOwnsCompany(String companyId) {
        com.ikonex.ibs_api.security.jwt.UserPrincipal user = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        java.util.UUID record = com.ikonex.ibs_api.platform.tenancy.TenantRegistry.lookupId(companyId);
        boolean allowed;
        if (user == null) {
            var binding = com.ikonex.ibs_api.platform.tenancy.TenantContext.current().orElse(null);
            allowed = binding == null     // direct calls from tests and legacy unbound callers keep working
                    || binding.scope() == com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope.PLATFORM
                    || (record != null && record.equals(binding.tenantId()));
        } else if (com.ikonex.ibs_api.network.infrastructure.service.CompanyAssignmentCascade.isPlatformAdmin(user)) {
            String selected = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
            allowed = selected == null || selected.isBlank()
                    || (record != null && record.equals(com.ikonex.ibs_api.platform.tenancy.TenantRegistry.lookupId(selected)));
        } else {
            String operatorCompany = user.getCompanyScope() != null ? user.getCompanyScope() : user.getCompanyId();
            allowed = operatorCompany != null && companyId != null && operatorCompany.equalsIgnoreCase(companyId);
        }
        if (!allowed) {
            throw new ApiException("This payment belongs to another company.", HttpStatus.FORBIDDEN);
        }
    }

    @Transactional(readOnly = true)
    public HotspotSession getVoucherStatus(String voucherCode) {
        String code = voucherCode == null ? null : voucherCode.trim().toUpperCase();
        if (code == null || code.isBlank()) {
            throw new ApiException("Voucher code is required.", HttpStatus.BAD_REQUEST);
        }
        return sessionRepository.findFirstByVoucherCodeIgnoreCaseOrderByCreatedAtDesc(code)
                .orElseThrow(() -> new ApiException("Voucher code not found. Please check the code and try again.", HttpStatus.NOT_FOUND));
    }

    // ── Generate random voucher code ───────────────────────────────────────
    private String generateVoucherCode() {
        String uuid = UUID.randomUUID().toString().replace("-", "").toUpperCase();
        return uuid.substring(0, 8);
    }

    private String generateUniqueVoucherCode() {
        String voucherCode;
        do {
            voucherCode = generateVoucherCode();
        } while (sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(voucherCode).isPresent());
        return voucherCode;
    }

    /** Ambiguity-free alphabet (no 0/O, 1/I/L) for configurable-length finance codes. */
    public static final String VOUCHER_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final String AMBIGUOUS_CODE_CHARS = "[01ILO]";

    /**
     * Pre-generates {@code quantity} unique, collision-checked voucher codes using
     * {@link #VOUCHER_ALPHABET}. The optional prefix narrows the code length; the
     * remainder is random alphabet characters. Used by the finance voucher-batch
     * service; codes remain plain {@code hotspot_session.voucher_code} rows.
     */
    public List<String> generateVoucherCodes(int quantity, String prefix, int codeLength) {
        if (quantity < 1 || quantity > 500) {
            throw new ApiException("Voucher quantity must be between 1 and 500", HttpStatus.BAD_REQUEST);
        }
        // The admin UI promises I, L, O, 0 and 1 never appear in codes — prefixes included.
        String effectivePrefix = prefix != null
                ? prefix.trim().toUpperCase().replaceAll(AMBIGUOUS_CODE_CHARS, "")
                : "";
        if (!effectivePrefix.isEmpty() && (effectivePrefix.length() > 8 || !effectivePrefix.matches("[A-Z0-9]+"))) {
            throw new ApiException("Voucher code prefix must be <= 8 alphanumeric characters", HttpStatus.BAD_REQUEST);
        }
        int length = codeLength;
        if (length < 4 || length > 12) {
            length = 8;
        }
        if (effectivePrefix.length() > length) {
            throw new ApiException("Voucher code prefix exceeds code length", HttpStatus.BAD_REQUEST);
        }
        int randomLen = length - effectivePrefix.length();
        java.security.SecureRandom random = new java.security.SecureRandom();
        List<String> codes = new ArrayList<>(quantity);
        while (codes.size() < quantity) {
            StringBuilder sb = new StringBuilder(effectivePrefix);
            for (int i = 0; i < randomLen; i++) {
                sb.append(VOUCHER_ALPHABET.charAt(random.nextInt(VOUCHER_ALPHABET.length())));
            }
            String code = sb.toString();
            if (sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(code).isEmpty()
                    && !codes.contains(code)) {
                codes.add(code);
            }
        }
        return codes;
    }

    private static final java.security.SecureRandom BATCH_ID_RANDOM = new java.security.SecureRandom();
    private static final int BATCH_ID_SUFFIX_LENGTH = 6;

    /**
     * Stable voucher batch id: {@code VBH-yyyyMMdd-HHmmss-XXXXXX} (EAT wall clock +
     * 6 chars of {@link #VOUCHER_ALPHABET}, ~1e9 combinations per second). The old
     * second-resolution id collided when two admins minted in the same second,
     * merging two batches for print/export/stats. Checked against existing rows too.
     */
    String generateVoucherBatchId() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder sb = new StringBuilder(LocalDateTime.now(EAT_ZONE).format(VOUCHER_BATCH_FORMAT)).append('-');
            for (int i = 0; i < BATCH_ID_SUFFIX_LENGTH; i++) {
                sb.append(VOUCHER_ALPHABET.charAt(BATCH_ID_RANDOM.nextInt(VOUCHER_ALPHABET.length())));
            }
            String candidate = sb.toString();
            if (!sessionRepository.existsByVoucherBatchId(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate a unique voucher batch id");
    }

    private String normalizeVoucherType(String voucherType) {
        if (voucherType == null || voucherType.isBlank()) {
            return "PAID";
        }
        String normalized = voucherType.trim().toUpperCase();
        if (!"DEMO".equals(normalized) && !"PAID".equals(normalized) && !"MIGRATION".equals(normalized)) {
            throw new ApiException("voucherType must be DEMO, PAID or MIGRATION", HttpStatus.BAD_REQUEST);
        }
        return normalized;
    }

    private void syncHotspotVoucherToRadius(HotspotSession session) {
        syncHotspotVoucherToRadius(session, session.getMacAddress());
    }

    /** Rewrites the session's RADIUS rows from its current expiry (after the expiry was moved). */
    public void resyncRadius(HotspotSession session) {
        syncHotspotVoucherToRadius(session);
    }

    /** Removes the session's RADIUS rows and drops it from the router (pause). */
    public void cutOff(HotspotSession session) {
        if (session.getDevice() != null) {
            Hibernate.initialize(session.getDevice());
        }
        releaseLogins(session);
    }

    /**
     * The end written to RADIUS. A purchase still waiting for its first sign-in gets the latest
     * end it can have (its deadline plus the package length): the router fixes a sign-in's time
     * limit when the sign-in starts, so the first sign-in must not be cut at the deadline. The
     * exact end is written at the first sign-in, and the expiry job signs the device off on time.
     */
    private static LocalDateTime radiusEndOf(HotspotSession session) {
        if (Boolean.TRUE.equals(session.getAwaitsFirstSignIn()) && session.getExpiresAt() != null) {
            return session.getExpiresAt().plusSeconds(packageSeconds(session));
        }
        return session.getExpiresAt();
    }

    private void syncHotspotVoucherToRadius(HotspotSession session, String macToBind) {
        Optional<NetPackage> pkg = session.getPackageId() == null
                ? Optional.empty()
                : netPackageRepository.findById(session.getPackageId());
        hotspotRadiusService.createHotspotUsersBatch(List.of(new HotspotRadiusService.HotspotRadiusBatchRequest(
                session.getVoucherCode(),
                session.getBandwidthProfile(),
                radiusEndOf(session),
                session.getConcurrentUserLimit(),
                macToBind != null ? macToBind : session.getMacAddress(),
                session.getClientPhone(),
                pkg.map(NetPackage::getIdleTimeoutSeconds).orElse(null),
                pkg.map(NetPackage::getDataCapMb).map(this::toIntegerDataCap).orElse(null),
                pkg.map(NetPackage::getLoginTimeWindow).orElse(null),
                pkg.map(NetPackage::getAcctInterimIntervalSeconds).orElse(null)
        )));
    }

    private void warnIfHotspotRadiusMissing(NetworkDevice device) {
        if (device == null) {
            return;
        }
        try {
            connectToDevice(device);
            List<Map<String, String>> radiusPrint = mikrotikClient.executeCommand("/radius/print", "?service=hotspot");
            boolean hasRadiusService = radiusPrint.stream()
                    .anyMatch(r -> {
                        String service = r.get("service");
                        return service != null && service.toLowerCase().contains("hotspot");
                    });

            List<Map<String, String>> hotspotPrint = mikrotikClient.executeCommand("/ip/hotspot/print");
            boolean useRadiusYes = hotspotPrint.stream()
                    .anyMatch(h -> "yes".equalsIgnoreCase(h.get("use-radius")));

            if (!hasRadiusService || !useRadiusYes) {
                log.warn("[Hotspot-Radius-Provisioning-Missing] deviceId={} deviceName={} missingRadiusService={} missingUseRadius={} commands=\"/radius/add service=hotspot address=92.205.59.234 secret=<RADIUS_SHARED_SECRET> authentication-port=1812 accounting-port=1813 timeout=3s; /ip/hotspot/set [find] use-radius=yes accounting=yes\"",
                        device.getId(), device.getName(), !hasRadiusService, !useRadiusYes);
            }
        } catch (Exception e) {
            log.warn("[Hotspot-Radius-Provisioning-Check-Failed] deviceId={} deviceName={} error={}",
                    device.getId(), device.getName(), e.getMessage());
        } finally {
            try {
                mikrotikClient.disconnect();
            } catch (Exception ignored) {}
        }
    }

    // ── Provision MikroTik to use RADIUS for hotspot ──────────────────────
    @Transactional
    public void provisionHotspotRadius(Long deviceId, String radiusServerIp, String radiusSecret) {
        NetworkDevice device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new RuntimeException("Device not found: " + deviceId));
                
        try {
            connectToDevice(device);
            
            // Add RADIUS server to MikroTik
            List<Map<String, String>> existingRadius = mikrotikClient.executeCommand("/radius/print", "?service=hotspot");
            existingRadius.stream()
                    .map(r -> r.get(".id"))
                    .filter(id -> id != null)
                    .forEach(id -> mikrotikClient.executeCommand("/radius/remove", "=.id=" + id));
            
            mikrotikClient.executeCommand(
                    "/radius/add",
                    "=service=hotspot",
                    "=address=" + radiusServerIp,
                    "=secret=" + radiusSecret,
                    "=authentication-port=1812",
                    "=accounting-port=1813",
                    "=timeout=3s"
            );
            
            setHotspotServersRadiusEnabled();

            applyHotspotRadiusFixupCommands();
            
            // the password here was typed in by a person: record which one, so a wrong one shows up
            if (radiusSecretTracker != null) {
                radiusSecretTracker.recordGivenToDevice(device.getId(), radiusSecret, "MANUAL_PUSH");
            }
            log.info("[Hotspot-Radius] Provisioned RADIUS on MikroTik: {}", device.getName());
        } catch (Exception e) {
            log.error("[Hotspot-Radius] Failed to provision RADIUS on {}: {}", device.getName(), e.getMessage());
            throw new RuntimeException("Failed to provision RADIUS: " + e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    @Transactional
    public void fixupHotspotRadiusProvisioning(Long deviceId) {
        NetworkDevice device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new RuntimeException("Device not found: " + deviceId));
        try {
            connectToDevice(device);
            applyHotspotRadiusFixupCommands();
            log.info("[Hotspot-Radius] Fixup completed on MikroTik: {}", device.getName());
        } catch (Exception e) {
            log.error("[Hotspot-Radius] Fixup failed on {}: {}", device.getName(), e.getMessage());
            throw new RuntimeException("Failed to fixup hotspot RADIUS: " + e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    private void applyHotspotRadiusFixupCommands() {
        setHotspotServersRadiusEnabled();

        List<Map<String, String>> profiles = mikrotikClient.executeCommand("/ip/hotspot/profile/print");
        for (Map<String, String> profile : profiles) {
            String id = profile.get(".id");
            if (id == null) continue;
            List<String> baseParams = new ArrayList<>(List.of(
                    "=.id=" + id,
                    "=use-radius=yes",
                    "=radius-accounting=yes",
                    "=radius-interim-update=5m",
                    "=mac-auth-mode=mac-as-username-and-password",
                    "=login-by=cookie,http-pap,http-chap,mac",
                    "=mac-cookie-timeout=3d"
            ));
            boolean applied = false;
            // RouterOS v7 names the property radius-mac-format; older v6 uses mac-auth-format.
            for (String formatKey : List.of("radius-mac-format", "mac-auth-format")) {
                try {
                    List<String> command = new ArrayList<>(baseParams);
                    command.add("=" + formatKey + "=XX:XX:XX:XX:XX:XX");
                    mikrotikClient.executeCommand("/ip/hotspot/profile/set", command.toArray(String[]::new));
                    applied = true;
                    break;
                } catch (Exception e) {
                    log.warn("[Hotspot-Radius] profile set with {} failed for profile {} (older v6 router?): {}",
                            formatKey, id, e.getMessage());
                }
            }
            if (!applied) {
                log.error("[Hotspot-Radius] Failed to apply radius profile settings on profile {}: "
                        + "both radius-mac-format and mac-auth-format were rejected", id);
            }
        }

        List<Map<String, String>> radiusRows = mikrotikClient.executeCommand("/radius/print", "?service=hotspot");
        radiusRows.stream()
                .map(r -> r.get(".id"))
                .filter(id -> id != null)
                .forEach(id -> mikrotikClient.executeCommand(
                        "/radius/set", "=.id=" + id, "=interim-update=5m", "=timeout=3s"));

        List<Map<String, String>> userProfiles = mikrotikClient.executeCommand("/ip/hotspot/user/profile/print");
        for (Map<String, String> userProfile : userProfiles) {
            String id = userProfile.get(".id");
            if (id == null) continue;
            List<String> params = new ArrayList<>();
            params.add("/ip/hotspot/user/profile/set");
            params.add("=.id=" + id);
            params.add("=mac-cookie-timeout=3d");
            if (userProfile.get("shared-users") == null || userProfile.get("shared-users").isBlank()) {
                params.add("=shared-users=1");
            }
            mikrotikClient.executeCommand(params.get(0), params.subList(1, params.size()).toArray(String[]::new));
        }

        ensureWalledGardenEntries();
    }

    private void setHotspotServersRadiusEnabled() {
        List<Map<String, String>> hotspots = mikrotikClient.executeCommand("/ip/hotspot/print");
        hotspots.stream()
                .map(h -> h.get(".id"))
                .filter(id -> id != null && !id.isBlank())
                .forEach(id -> mikrotikClient.executeCommand(
                        "/ip/hotspot/set",
                        "=.id=" + id,
                        "=use-radius=yes",
                        "=accounting=yes"));
    }

    private void ensureWalledGardenEntries() {
        List<Map<String, String>> existing = mikrotikClient.executeCommand("/ip/hotspot/walled-garden/ip/print");
        addWalledGardenHost(existing, walledGardenApiHost, "IBS-API");
        if (mpesaTrustedCidrs != null) {
            for (String cidr : mpesaTrustedCidrs) {
                addWalledGardenAddress(existing, cidr, "IBS-MPESA");
            }
        }
        if (walledGardenExtraHosts != null) {
            for (String host : walledGardenExtraHosts) {
                addWalledGardenHost(existing, host, "IBS-EXTRA");
            }
        }
    }

    private void addWalledGardenHost(List<Map<String, String>> existing, String host, String commentPrefix) {
        if (host == null || host.isBlank()) return;
        String trimmed = host.trim();
        boolean present = existing.stream()
                .anyMatch(row -> trimmed.equals(row.get("dst-host")) && hasIbsComment(row, commentPrefix));
        if (!present) {
            mikrotikClient.executeCommand("/ip/hotspot/walled-garden/ip/add",
                    "=action=accept", "=dst-host=" + trimmed, "=comment=" + commentPrefix + " " + trimmed);
        }
    }

    private void addWalledGardenAddress(List<Map<String, String>> existing, String address, String commentPrefix) {
        if (address == null || address.isBlank()) return;
        String trimmed = address.trim();
        boolean present = existing.stream()
                .anyMatch(row -> trimmed.equals(row.get("dst-address")) && hasIbsComment(row, commentPrefix));
        if (!present) {
            mikrotikClient.executeCommand("/ip/hotspot/walled-garden/ip/add",
                    "=action=accept", "=dst-address=" + trimmed, "=comment=" + commentPrefix + " " + trimmed);
        }
    }

    private boolean hasIbsComment(Map<String, String> row, String commentPrefix) {
        String comment = row.get("comment");
        return comment != null && comment.startsWith(commentPrefix);
    }

    // ── STEP 3: Reconnection check ─────────────────────────────────────────
    /**
     * Asked by the portal when it opens: does this device already have paid time? A device
     * whose MAC login did not happen by itself (after a power cut, a Wi-Fi drop) is signed back
     * in. Only the device the serving router sees at the caller's address is signed in, so a
     * MAC typed into the request never opens someone else's session.
     */
    @Transactional
    public ReconnectResponse checkReconnect(String macAddress, String ipAddress) {
        ReconnectResponse response = new ReconnectResponse();
        response.setHasActiveSession(false);
        response.setMessage("No active session. Please purchase a package.");

        String mac = safeNormalizeMac(macAddress);
        if (mac == null || ZERO_MAC_ADDRESS.equals(mac) || ipAddress == null || ipAddress.isBlank()) {
            return response;
        }
        LocalDateTime now = BusinessTime.nowEat();
        Optional<HotspotSession> found = sessionRepository
                .findFirstByMacAddressAndSessionStatusAndExpiresAtAfterOrderByExpiresAtDesc(mac, "ACTIVE", now);
        if (found.isEmpty()) {
            return response;
        }
        HotspotSession session = found.get();
        NetworkDevice router = signedPortalRouter().orElse(session.getDevice());
        if (router == null) {
            return response;
        }
        if (Boolean.TRUE.equals(session.getDeviceLocked()) && session.getDevice() != null
                && !session.getDevice().getId().equals(router.getId())) {
            return response;
        }
        if (!mac.equals(resolvePhysicalMacFromRouter(router, ipAddress).orElse(null))) {
            log.warn("[Hotspot] Reconnect refused for MAC {}: router {} does not see it at {}",
                    mac, router.getName(), ipAddress);
            return response;
        }

        session.setDevice(router);
        session.setIpAddress(ipAddress.trim());
        sessionRepository.save(session);
        // the login carries the current end time, which an outage credit may just have moved
        syncHotspotVoucherToRadius(session);
        loginAfterCommit(session);

        long minutesLeft = Math.max(0, ChronoUnit.MINUTES.between(now, session.getExpiresAt()));
        response.setHasActiveSession(true);
        response.setMessage("Welcome back! You have " + minutesLeft + " minutes remaining.");
        response.setExpiresAt(ApiTime.fromEat(session.getExpiresAt()));
        response.setMinutesRemaining(minutesLeft);
        response.setPackageName(session.getPackageName());
        log.info("[Hotspot] Reconnect — MAC: {} on {}, {} min left", mac, router.getName(), minutesLeft);
        return response;
    }

    // ── Get saved devices for quick-select ────────────────────────────────
    public List<SavedDeviceResponse> getSavedDevices(String phoneNumber) {
        // When the request is bound to a company (signed router id, or a signed-in user), only
        // devices seen in that company are offered: a phone number is not unique across companies.
        java.util.UUID company = com.ikonex.ibs_api.platform.tenancy.TenantContext.current()
                .filter(binding -> binding.scope() == com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope.TENANT)
                .map(com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding::tenantId)
                .orElse(null);
        return macHistoryRepository
                .findByPhoneNumberOrderByLastUsedAtDesc(PhoneUtil.normalizePhone(phoneNumber))
                .stream()
                .filter(device -> company == null || company.equals(device.getTenantId()))
                .map(this::toSavedDeviceResponse)
                .collect(Collectors.toList());
    }

    /** ACTIVE sessions on one router, inside the caller's tenant/station scope (another tenant's router → empty). */
    public List<HotspotSessionResponse> getActiveSessions(Long deviceId) {
        TenantScope scope = resolveTenantScope(null, null);
        return sessionRepository.findAll(
                        sessionSearchSpec(null, deviceId, "ACTIVE", null, null, scope.stationId(), scope.companyId()),
                        org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt"))
                .stream()
                .map(this::toSessionResponse)
                .collect(Collectors.toList());
    }

    public Page<HotspotSessionResponse> searchSessions(String clientPhone,
                                                       Long deviceId,
                                                       String status,
                                                       LocalDateTime startDate,
                                                       LocalDateTime endDate,
                                                       Pageable pageable) {
        return searchSessions(clientPhone, deviceId, status, startDate, endDate,
                null, null, null, null, null, pageable);
    }

    public Page<HotspotSessionResponse> searchSessions(String clientPhone,
                                                       Long deviceId,
                                                       String status,
                                                       LocalDateTime startDate,
                                                       LocalDateTime endDate,
                                                       String voucherCode,
                                                       String voucherBatchId,
                                                       String voucherState,
                                                       String stationId,
                                                       String companyId,
                                                       Pageable pageable) {
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) {
            throw new ApiException("endDate cannot be before startDate", HttpStatus.BAD_REQUEST);
        }
        TenantScope scope = resolveTenantScope(stationId, companyId);
        return sessionRepository.findAll(sessionSearchSpec(clientPhone, deviceId, normalizeStatus(status),
                        startDate, endDate, scope.stationId(), scope.companyId(), voucherCode, voucherBatchId,
                        normalizeVoucherState(voucherState), null, false), pageable)
                .map(this::toSessionResponse);
    }

    public Page<HotspotSessionResponse> searchVouchers(String search,
                                                       String voucherState,
                                                       String stationId,
                                                       String companyId,
                                                       Pageable pageable) {
        return searchVouchers(search, voucherState, stationId, companyId, null, false, pageable);
    }

    /**
     * Voucher list.
     *
     * @param source     MINTED | PURCHASED | ALL (default ALL, the historical behavior)
     * @param issuedOnly keep only issued vouchers (minted, migration, compensation —
     *                   all carry a batch id) and drop raw M-Pesa purchase sessions,
     *                   whose batch id is "HOT-&lt;paymentId&gt;" or unset while pending.
     */
    public Page<HotspotSessionResponse> searchVouchers(String search,
                                                       String voucherState,
                                                       String stationId,
                                                       String companyId,
                                                       String source,
                                                       boolean issuedOnly,
                                                       Pageable pageable) {
        String normalizedSource = normalizeVoucherSource(source, SOURCE_ALL);
        String state = normalizeVoucherState(voucherState);
        TenantScope scope = resolveTenantScope(stationId, companyId);
        Specification<HotspotSession> spec = sessionSearchSpec(null, null, null, null, null,
                scope.stationId(), scope.companyId(), null, null, state, search, true)
                .and(voucherSourceSpec(normalizedSource));
        // Same row set as /vouchers/statistics: unpaid purchase attempts are not vouchers,
        // unless the caller explicitly asks for voucherState PENDING or FAILED.
        if (!"PENDING".equals(state) && !"FAILED".equals(state)) {
            spec = spec.and(excludeUnpaidPurchases());
        }
        if (issuedOnly) {
            spec = spec.and((root, query, cb) -> cb.and(
                    cb.isNotNull(root.get("voucherBatchId")),
                    cb.notLike(root.get("voucherBatchId"), "HOT-%")));
        }
        Pageable effective = pageable.getSort().isSorted() ? pageable
                : org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                        org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt"));
        return sessionRepository.findAll(spec, effective).map(this::toSessionResponse);
    }

    public List<HotspotSessionResponse> exportVouchers(String search,
                                                       String voucherState,
                                                       String voucherBatchId,
                                                       String stationId,
                                                       String companyId) {
        TenantScope scope = resolveTenantScope(stationId, companyId);
        return sessionRepository.findAll(sessionSearchSpec(null, null, null, null, null,
                        scope.stationId(), scope.companyId(), null, voucherBatchId,
                        normalizeVoucherState(voucherState), search, true))
                .stream()
                .map(this::toSessionResponse)
                .toList();
    }

    public List<HotspotSessionResponse> getPrintableVouchers(String voucherBatchId,
                                                             String stationId,
                                                             String companyId) {
        if (voucherBatchId == null || voucherBatchId.isBlank()) {
            throw new ApiException("voucherBatchId is required", HttpStatus.BAD_REQUEST);
        }
        TenantScope scope = resolveTenantScope(stationId, companyId);
        return sessionRepository.findAll(sessionSearchSpec(null, null, null, null, null,
                        scope.stationId(), scope.companyId(), null, voucherBatchId,
                        null, null, true))
                .stream()
                .map(this::toSessionResponse)
                .toList();
    }

    /**
     * Tenant scope for every voucher/session read and for minting.
     * <ul>
     *   <li>Company: {@link ScopedQueryService#resolveEffectiveCompanyScope} rules.
     *       Non-SYSADMIN callers are locked to their JWT company; asking for another
     *       company is 403. SYSADMIN gets the selected tenant context, else the
     *       requested companyId, else null (= all tenants, reads only).</li>
     *   <li>Station: roles below 02 (e.g. 03 staff) that carry a station in their
     *       JWT are locked to it (another station is 403). SYSADMIN/ADMIN/01/02 may
     *       filter by any station inside their company scope.</li>
     * </ul>
     */
    TenantScope resolveTenantScope(String requestedStationId, String requestedCompanyId) {
        UserPrincipal user = scopedQueryService.getCurrentUser();
        String requestedCompany = blankToNull(requestedCompanyId);
        String companyId = scopedQueryService.resolveEffectiveCompanyScope(requestedCompany);
        if (companyId == null && isSuperAdmin(user)) {
            companyId = requestedCompany;
        }

        String stationId = blankToNull(requestedStationId);
        if (user != null && !isSystemOrAdmin(user) && user.getStationId() != null && !user.getStationId().isBlank()) {
            if (stationId != null && !stationId.equals(user.getStationId())) {
                log.warn("RLS Violation: User '{}' requested unauthorized station: {}", user.getUsername(), stationId);
                throw new AccessDeniedException("Unauthorized station scope requested.");
            }
            stationId = user.getStationId();
        }
        return new TenantScope(stationId, companyId);
    }

    /**
     * Minting needs one concrete tenant. A SYSADMIN in the all-companies view who
     * chose a router mints for that router's company (and station): the router
     * already names exactly one tenant. Without a company or a router it is
     * 400 COMPANY_CONTEXT_REQUIRED. Company users stay pinned to their JWT company;
     * a router of another company is refused later by resolveManualCompanyId.
     */
    private MintScope resolveMintScope(String requestedCompanyId, String requestedStationId, Long deviceId) {
        TenantScope scope = resolveTenantScope(requestedStationId, requestedCompanyId);
        if (scope.companyId() == null && deviceId != null) {
            NetworkDevice router = deviceRepository.findById(deviceId)
                    .filter(d -> Boolean.TRUE.equals(d.getActive()) && isMikrotikDevice(d))
                    .orElseThrow(() -> new ApiException("Router " + deviceId + " is not an active MikroTik",
                            HttpStatus.BAD_REQUEST));
            if (router.getCompanyId() == null || router.getCompanyId().isBlank()) {
                throw new CodedApiException(COMPANY_CONTEXT_REQUIRED,
                        "Router " + router.getName() + " has no company. Assign it to a company before minting.",
                        HttpStatus.BAD_REQUEST);
            }
            return new MintScope(scope.stationId() != null ? scope.stationId() : router.getStationId(),
                    router.getCompanyId());
        }
        if (scope.companyId() == null) {
            throw new CodedApiException(COMPANY_CONTEXT_REQUIRED,
                    "Select a company (companyId or tenant context) before minting vouchers",
                    HttpStatus.BAD_REQUEST);
        }
        return new MintScope(scope.stationId(), scope.companyId());
    }

    private static boolean isSuperAdmin(UserPrincipal user) {
        if (user == null || user.getRole() == null) {
            return false;
        }
        String role = user.getRole().toUpperCase();
        return role.equals("SYSADMIN") || role.equals("SUPER_ADMIN")
                || role.equals("ROLE_SYSADMIN") || role.equals("ROLE_SUPER_ADMIN");
    }

    private static boolean isSystemOrAdmin(UserPrincipal user) {
        if (user == null || user.getRole() == null) {
            return false;
        }
        String role = user.getRole().trim().toUpperCase();
        if (role.startsWith("ROLE_")) {
            role = role.substring("ROLE_".length());
        }
        return java.util.Arrays.asList(SecurityUtils.SYSTEM_OR_ADMIN_ROLES).contains(role) || isSuperAdmin(user);
    }

    record TenantScope(String stationId, String companyId) {}

    private record MintScope(String stationId, String companyId) {}

    /** Session KPIs per router and/or phone, always inside the caller's tenant/station scope. */
    public HotspotSessionStatsResponse getSessionStats(Long deviceId, String clientPhone) {
        TenantScope scope = resolveTenantScope(null, null);
        String phone = blankToNull(clientPhone);
        java.util.function.Function<String, Long> countStatus = status -> sessionRepository.count(
                sessionSearchSpec(phone, deviceId, status, null, null, scope.stationId(), scope.companyId()));
        long total = countStatus.apply(null);
        Object[] usage = normalizeUsageResult(
                sessionRepository.sumUsageScoped(deviceId, phone, scope.stationId(), scope.companyId()));
        return HotspotSessionStatsResponse.builder()
                .totalSessions(total)
                .activeSessions(countStatus.apply("ACTIVE"))
                .completedSessions(countStatus.apply("DISCONNECTED") + countStatus.apply("EXPIRED"))
                .pendingSessions(countStatus.apply("PENDING"))
                .failedSessions(countStatus.apply("FAILED"))
                .totalUploadedBytes(toLong(usage[0]))
                .totalDownloadedBytes(toLong(usage[1]))
                .build();
    }

    public static final String SOURCE_MINTED = "MINTED";
    public static final String SOURCE_PURCHASED = "PURCHASED";
    public static final String SOURCE_ALL = "ALL";
    private static final LocalDateTime WINDOW_MIN = LocalDateTime.of(1970, 1, 1, 0, 0);
    private static final LocalDateTime WINDOW_MAX = LocalDateTime.of(9999, 1, 1, 0, 0);

    /** Backward-compatible overload: all time, all sources. */
    public HotspotVoucherStatsResponse getVoucherStats(String stationId, String companyId) {
        return getVoucherStats(stationId, companyId, null, null, null);
    }

    /**
     * Voucher KPIs (#12). Definitions, all computed over the same row set:
     * <ul>
     *   <li>row set = hotspot_session rows with a voucher code, inside the caller's
     *       tenant scope ({@link #resolveTenantScope}), filtered by {@code source}
     *       and by created_at within [from 00:00, to+1 00:00) Africa/Nairobi.
     *       Purchase attempts that never paid (status PENDING or FAILED) are not
     *       vouchers and are excluded.</li>
     *   <li>source ALL (default, same default as GET /vouchers so tiles and list
     *       agree) | MINTED = admin/finance minted (payer_phone 'MANUAL') |
     *       PURCHASED = paid M-Pesa captive-portal purchases (batch HOT-*).</li>
     *   <li>usedCodes = redeemed_at IS NOT NULL, or (purchase) mpesa_reference IS NOT NULL;
     *       a paid purchase stays used after it expires.</li>
     *   <li>unusedCodes = not used AND status ACTIVE (still redeemable).</li>
     *   <li>expiredUnusedCodes = not used AND status EXPIRED (shelf life ran out).</li>
     *   <li>batches = distinct voucher_batch_id in the row set.</li>
     *   <li>redemptionRatePercent = round(usedCodes * 100 / totalVoucherCodes), 0 when empty.</li>
     * </ul>
     */
    public HotspotVoucherStatsResponse getVoucherStats(String stationId, String companyId,
                                                       java.time.LocalDate from, java.time.LocalDate to,
                                                       String source) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new ApiException("to cannot be before from", HttpStatus.BAD_REQUEST);
        }
        String normalizedSource = normalizeVoucherSource(source, SOURCE_ALL);
        TenantScope scope = resolveTenantScope(stationId, companyId);
        LocalDateTime windowStart = from != null ? from.atStartOfDay() : WINDOW_MIN;
        LocalDateTime windowEnd = to != null ? to.plusDays(1).atStartOfDay() : WINDOW_MAX;

        Specification<HotspotSession> base = sessionSearchSpec(null, null, null, null, null,
                scope.stationId(), scope.companyId(), null, null, null, null, true)
                .and(createdWithin(windowStart, windowEnd))
                .and(voucherSourceSpec(normalizedSource))
                .and(excludeUnpaidPurchases());
        long total = sessionRepository.count(base);
        long used = sessionRepository.count(base.and(usedSpec()));
        long unused = sessionRepository.count(base
                .and(Specification.not(usedSpec()))
                .and((root, q, cb) -> cb.equal(cb.upper(root.get("sessionStatus")), "ACTIVE")));
        long expiredUnused = sessionRepository.count(base
                .and(Specification.not(usedSpec()))
                .and((root, q, cb) -> cb.equal(cb.upper(root.get("sessionStatus")), "EXPIRED")));
        long batches = sessionRepository.countDistinctVoucherBatchIdsInWindow(
                scope.stationId(), scope.companyId(), windowStart, windowEnd, normalizedSource);
        long redemptionRate = total == 0 ? 0 : BigDecimal.valueOf(used)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total), 0, RoundingMode.HALF_UP)
                .longValue();
        return HotspotVoucherStatsResponse.builder()
                .totalVoucherCodes(total)
                .usedCodes(used)
                .unusedCodes(unused)
                .expiredUnusedCodes(expiredUnused)
                .batches(batches)
                .redemptionRatePercent(redemptionRate)
                .source(normalizedSource)
                .companyId(scope.companyId())
                .stationId(scope.stationId())
                .from(from)
                .to(to)
                .build();
    }

    /** Used = redeemed, or a purchase that was paid (M-Pesa receipt present). */
    static Specification<HotspotSession> usedSpec() {
        return (root, q, cb) -> cb.or(
                cb.isNotNull(root.get("redeemedAt")),
                cb.and(cb.notEqual(root.get("payerPhone"), MANUAL_PHONE), cb.isNotNull(root.get("mpesaReference"))));
    }

    /** Purchase attempts still PENDING or FAILED never became vouchers. Minted rows are never excluded. */
    static Specification<HotspotSession> excludeUnpaidPurchases() {
        return (root, q, cb) -> cb.or(
                cb.equal(root.get("payerPhone"), MANUAL_PHONE),
                cb.not(cb.upper(root.get("sessionStatus")).in("PENDING", "FAILED")));
    }

    String normalizeVoucherSource(String source, String defaultSource) {
        if (source == null || source.isBlank()) {
            return defaultSource;
        }
        String normalized = source.trim().toUpperCase();
        if (!SOURCE_MINTED.equals(normalized) && !SOURCE_PURCHASED.equals(normalized) && !SOURCE_ALL.equals(normalized)) {
            throw new ApiException("source must be MINTED, PURCHASED or ALL", HttpStatus.BAD_REQUEST);
        }
        return normalized;
    }

    private static Specification<HotspotSession> createdWithin(LocalDateTime startInclusive, LocalDateTime endExclusive) {
        return (root, q, cb) -> cb.and(
                cb.greaterThanOrEqualTo(root.get("createdAt"), startInclusive),
                cb.lessThan(root.get("createdAt"), endExclusive));
    }

    /** MINTED = payer_phone 'MANUAL' (set only by the mint loop); PURCHASED = everything else. */
    static Specification<HotspotSession> voucherSourceSpec(String source) {
        return (root, q, cb) -> switch (source) {
            case SOURCE_MINTED -> cb.equal(root.get("payerPhone"), MANUAL_PHONE);
            case SOURCE_PURCHASED -> cb.notEqual(root.get("payerPhone"), MANUAL_PHONE);
            default -> cb.conjunction();
        };
    }

    private Object[] normalizeUsageResult(Object[] usage) {
        if (usage == null) {
            return new Object[] {0L, 0L};
        }
        if (usage.length == 1 && usage[0] instanceof Object[] nested) {
            return nested;
        }
        return usage.length >= 2 ? usage : new Object[] {usage.length == 1 ? usage[0] : 0L, 0L};
    }

    private Specification<HotspotSession> sessionSearchSpec(String clientPhone,
                                                            Long deviceId,
                                                            String status,
                                                            LocalDateTime startDate,
                                                            LocalDateTime endDate,
                                                            String stationId,
                                                            String companyId) {
        return sessionSearchSpec(clientPhone, deviceId, status, startDate, endDate, stationId, companyId,
                null, null, null, null, false);
    }

    private Specification<HotspotSession> sessionSearchSpec(String clientPhone,
                                                            Long deviceId,
                                                            String status,
                                                            LocalDateTime startDate,
                                                            LocalDateTime endDate,
                                                            String stationId,
                                                            String companyId,
                                                            String voucherCode,
                                                            String voucherBatchId,
                                                            String voucherState,
                                                            String search,
                                                            boolean voucherOnly) {
        return (root, query, cb) -> {
            java.util.List<jakarta.persistence.criteria.Predicate> predicates = new java.util.ArrayList<>();
            if (clientPhone != null && !clientPhone.isBlank()) {
                predicates.add(cb.equal(root.get("clientPhone"), clientPhone));
            }
            if (deviceId != null) {
                predicates.add(cb.equal(root.get("device").get("id"), deviceId));
            }
            if (status != null && !status.isBlank()) {
                predicates.add(cb.equal(root.get("sessionStatus"), status));
            }
            if (startDate != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), startDate));
            }
            if (endDate != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), endDate));
            }
            if (stationId != null && !stationId.isBlank()) {
                predicates.add(cb.equal(root.get("stationId"), stationId));
            }
            if (companyId != null && !companyId.isBlank()) {
                predicates.add(cb.equal(root.get("companyId"), companyId));
            }
            if (voucherCode != null && !voucherCode.isBlank()) {
                predicates.add(cb.like(cb.upper(root.get("voucherCode")), "%" + voucherCode.trim().toUpperCase() + "%"));
            }
            if (voucherBatchId != null && !voucherBatchId.isBlank()) {
                predicates.add(cb.like(cb.upper(root.get("voucherBatchId")), "%" + voucherBatchId.trim().toUpperCase() + "%"));
            }
            if (voucherState != null && !voucherState.isBlank() && !"ALL".equals(voucherState)) {
                predicates.add(buildVoucherStatePredicate(root, cb, voucherState));
            }
            if (search != null && !search.isBlank()) {
                String like = "%" + search.trim().toUpperCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.upper(root.get("voucherCode")), like),
                        cb.like(cb.upper(root.get("packageName")), like),
                        cb.like(cb.upper(root.get("voucherBatchId")), like)
                ));
            }
            if (voucherOnly) {
                predicates.add(cb.isNotNull(root.get("voucherCode")));
                predicates.add(cb.notEqual(root.get("voucherCode"), ""));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
    }

    private jakarta.persistence.criteria.Predicate buildVoucherStatePredicate(
            jakarta.persistence.criteria.Root<HotspotSession> root,
            jakarta.persistence.criteria.CriteriaBuilder cb,
            String voucherState) {
        var status = cb.upper(root.get("sessionStatus"));
        var mac = cb.upper(root.get("macAddress"));
        var voucher = cb.upper(root.get("voucherCode"));
        var redeemedAt = root.get("redeemedAt");
        var unboundMac = cb.or(
                cb.isNull(root.get("macAddress")),
                cb.equal(cb.trim(root.get("macAddress")), ""),
                cb.equal(mac, ZERO_MAC_ADDRESS),
                cb.equal(mac, voucher)
        );
        return switch (voucherState) {
            case "UNUSED" -> cb.and(cb.equal(status, "ACTIVE"), cb.isNull(redeemedAt), unboundMac);
            case "USED" -> cb.and(cb.equal(status, "ACTIVE"), cb.or(cb.isNotNull(redeemedAt), cb.not(unboundMac)));
            case "EXPIRED" -> cb.equal(status, "EXPIRED");
            case "VOID" -> cb.or(cb.equal(status, "DISCONNECTED"), cb.equal(status, "REVOKED"));
            case "PENDING" -> cb.equal(status, "PENDING");
            case "FAILED" -> cb.equal(status, "FAILED");
            default -> throw new ApiException("Unsupported voucherState: " + voucherState, HttpStatus.BAD_REQUEST);
        };
    }

    // ── Get session history for a MAC ─────────────────────────────────────
    /** Session history for one MAC, inside the caller's tenant/station scope. */
    public List<HotspotSessionResponse> getSessionsByMac(String mac) {
        String normalized = MacUtils.normalize(mac);
        TenantScope scope = resolveTenantScope(null, null);
        Specification<HotspotSession> spec = sessionSearchSpec(null, null, null, null, null,
                scope.stationId(), scope.companyId())
                .and((root, q, cb) -> cb.equal(root.get("macAddress"), normalized));
        return sessionRepository.findAll(spec,
                        org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt"))
                .stream()
                .map(this::toSessionResponse)
                .collect(Collectors.toList());
    }

    // ── Disconnect a session ──────────────────────────────────────────────
    @Transactional
    public void disconnectSession(Long sessionId) {
        HotspotSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ApiException("Session not found: " + sessionId, HttpStatus.NOT_FOUND));
        assertOperatorOwnsCompany(session.getCompanyId());
        session.setSessionStatus("DISCONNECTED");
        session.setEndedAt(LocalDateTime.now());
        sessionRepository.save(session);
        releaseLogins(session);
        log.info("[Hotspot] Disconnected — MAC: {}", session.getMacAddress());
    }

    // ── Expire sessions (called by scheduler) ─────────────────────────────
    @Transactional
    public void expireOldSessions() {
        LocalDateTime now = BusinessTime.nowEat();
        findSessionsToExpire(now).forEach(session -> expireSession(session, now));
    }

    public List<HotspotSession> findSessionsToExpire(LocalDateTime now) {
        return sessionRepository.findSessionsExpiringSoon(now);
    }

    /**
     * The expiry job's end for one purchase. A purchase still waiting for its first sign-in whose
     * device did sign in after payment ({@code signedInAt}, read from RADIUS by the job for every
     * company) starts its package at that sign-in instead of ending at the sign-in deadline. The
     * accounting ingest normally records the first sign-in, but it reads each RADIUS record under
     * the router's company and misses a purchase booked to another company; those customers were
     * cut at 3 hours while online (seen 10-11 Nov 2026).
     */
    public void expireOrStartAtSignIn(HotspotSession session, LocalDateTime now, LocalDateTime signedInAt) {
        if (Boolean.TRUE.equals(session.getAwaitsFirstSignIn()) && signedInAt != null) {
            LocalDateTime end = signedInAt.plusSeconds(packageSeconds(session));
            session.setAwaitsFirstSignIn(false);
            session.setFirstSignInAt(signedInAt);
            session.setStartedAt(signedInAt);
            session.setExpiresAt(end);
            if (end.isAfter(now)) {
                sessionRepository.save(session);
                syncHotspotVoucherToRadius(session);
                log.warn("[Hotspot] Session {} ({}) signed in at {} but its first sign-in was not recorded; "
                        + "started from that sign-in, valid until {}", session.getId(), session.getCompanyId(), signedInAt, end);
                return;
            }
        }
        expireSession(session, now);
    }

    public void expireSession(HotspotSession session, LocalDateTime now) {
        session.setSessionStatus("EXPIRED");
        session.setEndedAt(now);
        sessionRepository.save(session);
        releaseLogins(session);
        log.info("[Hotspot] EXPIRED — MAC: {}", session.getMacAddress());
    }

    /**
     * Removes a finished package's RADIUS logins and signs its device out of the router, but
     * never what another running purchase still needs. The device's MAC login and its router
     * session are shared by every package bought on that device: a customer who paid again
     * before the first package ended (often because the first was slow to connect) was cut off
     * when the first ended, with the second still paid for. The phone-number login is shared by
     * every device one number pays for.
     */
    private void releaseLogins(HotspotSession session) {
        LocalDateTime now = BusinessTime.nowEat();
        Optional<HotspotSession> sameDevice = session.getMacAddress() == null ? Optional.empty()
                : sessionRepository.findFirstByMacAddressAndSessionStatusAndExpiresAtAfterOrderByExpiresAtDesc(
                                session.getMacAddress(), "ACTIVE", now)
                        .filter(other -> !other.getId().equals(session.getId()));
        boolean phoneStillPaying = session.getClientPhone() != null && session.getId() != null
                && sessionRepository.existsByClientPhoneAndSessionStatusAndExpiresAtAfterAndIdNot(
                        session.getClientPhone(), "ACTIVE", now, session.getId());
        if (session.getVoucherCode() != null) {
            hotspotRadiusService.deleteHotspotUser(session.getVoucherCode(),
                    sameDevice.isPresent() ? null : session.getMacAddress(),
                    phoneStillPaying ? null : session.getClientPhone());
        }
        if (sameDevice.isPresent()) {
            // the device's MAC login carries the running package's end time from now on
            syncHotspotVoucherToRadius(sameDevice.get());
            log.info("[Hotspot] Session {} ended; device {} stays signed in on session {}",
                    session.getId(), session.getMacAddress(), sameDevice.get().getId());
        } else if (session.getDevice() != null) {
            queueMikrotikUserRemoval(session);
        }
    }

    @Transactional
    public void handleRadiusAccounting(HotspotAccountingRequest request) {
        if (request.getUsername() == null || request.getUsername().isBlank()) {
            throw new ApiException("RADIUS accounting username is required", HttpStatus.BAD_REQUEST);
        }

        HotspotSession session = resolveAccountingSession(request.getUsername(), request.getCallingStationId())
                .orElseThrow(() -> new ApiException("Hotspot session not found for voucher", HttpStatus.NOT_FOUND));

        if (request.getFramedIpAddress() != null && !request.getFramedIpAddress().isBlank()) {
            session.setIpAddress(request.getFramedIpAddress());
        }
        // Malformed calling station id: log and keep the stored MAC rather than throwing
        // before the byte counters below are written.
        String callingStationMac = safeNormalizeMac(request.getCallingStationId());
        if (callingStationMac != null) {
            session.setMacAddress(callingStationMac);
        }
        applyUsage(session, request);
        startValidityOnFirstSignIn(session);

        String status = request.getAcctStatusType();
        if ("Interim-Update".equalsIgnoreCase(status)) {
            log.debug("[Hotspot-Accounting] Interim-Update sessionId={}, voucher={}, bytesIn={}, bytesOut={}, timestamp={}",
                    request.getAcctSessionId(),
                    request.getUsername(),
                    request.getAcctInputOctets(),
                    request.getAcctOutputOctets(),
                    LocalDateTime.now(ZoneId.of("Africa/Nairobi")));
        }
        if ("Start".equalsIgnoreCase(status) || "Alive".equalsIgnoreCase(status) || "Interim-Update".equalsIgnoreCase(status)) {
            if (resumesOnSignIn(session)) {
                session.setSessionStatus("ACTIVE");
                session.setEndedAt(null);
            }
        } else if ("Stop".equalsIgnoreCase(status)) {
            // A Stop only says the device left the router: a Wi-Fi drop, a phone asleep, or a
            // power cut (when the router boots, its Accounting-On closes every login at once).
            // Paid time keeps running, so the session is left as it is: the device signs back in
            // by itself, the outage credit finds it, and the expiry job ends it on time.
            if (session.getExpiresAt() == null) {
                session.setSessionStatus("DISCONNECTED");
                session.setEndedAt(LocalDateTime.now());
            }
        }

        sessionRepository.save(session);
    }

    /**
     * Usage across sign-ins. A record's counters cover one RADIUS sign-in (one Acct-Session-Id),
     * and a phone signs in many times during a package (Wi-Fi drops, power cuts, phone asleep).
     * The totals were overwritten with each sign-in's counters, so only the last one's usage
     * was kept. When a new sign-in appears, what the previous ones used is kept, and the totals
     * are that plus the current sign-in's counters.
     * <p>
     * Webhook senders may pass raw 32-bit octets plus gigawords; the radacct poller passes
     * totals already combined (gigawords null). Either way a sign-in's counter is the full
     * 64-bit cumulative byte count.
     */
    private void applyUsage(HotspotSession session, HotspotAccountingRequest request) {
        String signIn = request.getAcctSessionId() == null || request.getAcctSessionId().isBlank()
                ? null : request.getAcctSessionId().trim();
        if (signIn != null && !signIn.equals(session.getUsageAcctSessionId())) {
            if (session.getUsageAcctSessionId() != null) {
                session.setUsageClosedUpBytes(orZero(session.getDataUploadedBytes()));
                session.setUsageClosedDownBytes(orZero(session.getDataDownloadedBytes()));
            }
            session.setUsageAcctSessionId(signIn);
        }
        if (request.getAcctInputOctets() != null) {
            session.setDataUploadedBytes(orZero(session.getUsageClosedUpBytes())
                    + RadacctByteMath.combine(request.getAcctInputGigawords(), request.getAcctInputOctets()));
        }
        if (request.getAcctOutputOctets() != null) {
            session.setDataDownloadedBytes(orZero(session.getUsageClosedDownBytes())
                    + RadacctByteMath.combine(request.getAcctOutputGigawords(), request.getAcctOutputOctets()));
        }
    }

    private static long orZero(Long value) {
        return value == null ? 0L : value;
    }

    /**
     * Validity from the first sign-in (owner, 2026-11-10): the first accounting record of a paid
     * purchase starts its time. Until then expires_at is the last moment it may first be used.
     */
    private void startValidityOnFirstSignIn(HotspotSession session) {
        if (!Boolean.TRUE.equals(session.getAwaitsFirstSignIn()) || !"ACTIVE".equals(session.getSessionStatus())) {
            return;
        }
        LocalDateTime now = BusinessTime.nowEat();
        if (session.getExpiresAt() != null && !session.getExpiresAt().isAfter(now)) {
            return; // first used after its deadline: the expiry job ends it
        }
        session.setAwaitsFirstSignIn(false);
        session.setFirstSignInAt(now);
        session.setStartedAt(now);
        session.setExpiresAt(now.plusSeconds(packageSeconds(session)));
        // later sign-ins get the exact end; this one ends when the expiry job signs it off
        syncHotspotVoucherToRadius(session);
        log.info("[Hotspot] Session {} first signed in: valid until {}", session.getId(), session.getExpiresAt());
    }

    /** Length of the package the session was bought with, in seconds. */
    public static long packageSeconds(HotspotSession session) {
        return session.getSessionTimeout() != null && session.getSessionTimeout() > 0
                ? session.getSessionTimeout()
                : (long) (session.getDurationHours() != null ? session.getDurationHours() : 1) * 3600L;
    }

    /**
     * A Start or Interim for a session that is not ACTIVE. Until November 2026 a router Stop
     * ended a paid session (DISCONNECTED) while its time was still running; such a session is
     * taken back when its device signs in again. A late record never brings back a session
     * that was paused, revoked or expired, nor one staff disconnected or cut at its data limit
     * (those have no RADIUS login left).
     */
    private boolean resumesOnSignIn(HotspotSession session) {
        return "DISCONNECTED".equals(session.getSessionStatus())
                && session.getExpiresAt() != null
                && session.getExpiresAt().isAfter(BusinessTime.nowEat())
                && hotspotRadiusService.hasUncappedLogin(session.getVoucherCode());
    }

    // ── MikroTik: ensure bandwidth profile exists ──────────────────────────
    private void ensureProfileExistsOnMikrotik(NetworkDevice device,
                                                String profileName,
                                                NetPackage pkg) {
        if ("default".equals(profileName)) return; // default always exists

        try {
            connectToDevice(device);

            // Check if profile already exists
            List<Map<String, String>> profiles = mikrotikClient.executeCommand(
                    "/ip/hotspot/user/profile/print",
                    "?name=" + profileName);

            boolean exists = profiles.stream()
                    .anyMatch(p -> profileName.equals(p.get("name")));

            if (!exists) {
                // Create the profile with rate limit
                mikrotikClient.executeCommand(
                        "/ip/hotspot/user/profile/add",
                        "=name=" + profileName,
                        "=rate-limit=" + profileName,
                        "=shared-users=1"
                );
                log.info("[MikroTik] Created hotspot profile: {} on {}", profileName, device.getName());
            }
        } catch (Exception e) {
            log.warn("[MikroTik] Could not ensure profile {} on {}: {}",
                    profileName, device.getName(), e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    // ── MikroTik: create hotspot user ─────────────────────────────────────
    private void createMikrotikHotspotUser(HotspotSession session) {
        try {
            connectToDevice(session.getDevice());

            // Remove existing user if any (avoid duplicate error)
            List<Map<String, String>> existing = mikrotikClient.executeCommand(
                    "/ip/hotspot/user/print",
                    "?name=" + session.getMacAddress());
            existing.stream()
                    .map(u -> u.get(".id"))
                    .filter(id -> id != null)
                    .forEach(id -> mikrotikClient.executeCommand(
                            "/ip/hotspot/user/remove", "=.id=" + id));

            // Add fresh user
            mikrotikClient.executeCommand(
                    "/ip/hotspot/user/add",
                    "=name=" + session.getMacAddress(),
                    "=password=" + session.getMacAddress(),
                    "=profile=" + session.getBandwidthProfile(),
                    "=mac-address=" + session.getMacAddress(),
                    "=comment=session-" + session.getId()
            );
            log.info("[MikroTik] Hotspot user created — MAC: {} on {}",
                    session.getMacAddress(), session.getDevice().getName());
        } catch (Exception e) {
            log.error("[MikroTik] Failed to create user for MAC {}: {}",
                    session.getMacAddress(), e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    // ── MikroTik: auto-login the MAC so customer gets internet immediately ─
    private void loginMikrotikHotspotUser(HotspotSession session) {
        try {
            connectToDevice(session.getDevice());
            mikrotikClient.executeCommand(
                    "/ip/hotspot/active/login",
                    "=user=" + session.getMacAddress(),
                    "=password=" + session.getMacAddress(),
                    "=ip=" + session.getIpAddress(),
                    "=mac-address=" + session.getMacAddress()
            );
            log.info("[MikroTik] Auto-logged in MAC: {} on {}",
                    session.getMacAddress(), session.getDevice().getName());
        } catch (Exception e) {
            log.warn("[MikroTik] Auto-login failed for MAC {} — customer may need to refresh: {}",
                    session.getMacAddress(), e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    private void loginHotspotUserByVoucher(HotspotSession session) {
        try {
            connectToDevice(session.getDevice());
            mikrotikClient.executeCommand(
                    "/ip/hotspot/active/login",
                    "=user=" + session.getVoucherCode(),
                    "=password=" + session.getVoucherCode(),
                    "=ip=" + session.getIpAddress(),
                    "=mac-address=" + session.getMacAddress()
            );
            log.info("[MikroTik] RADIUS-mode auto-login via voucher: {}, MAC: {}, IP: {} on {}",
                    session.getVoucherCode(), session.getMacAddress(), session.getIpAddress(), session.getDevice().getName());
        } catch (Exception e) {
            log.warn("[MikroTik] Auto-login via voucher failed for session {}: {}", session.getId(), e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    // ── MikroTik: ensure user exists (reconnect) ───────────────────────────
    private void ensureMikrotikUserExists(HotspotSession session) {
        try {
            connectToDevice(session.getDevice());
            List<Map<String, String>> users = mikrotikClient.executeCommand(
                    "/ip/hotspot/user/print", "?name=" + session.getMacAddress());
            boolean exists = users.stream()
                    .anyMatch(u -> session.getMacAddress().equals(u.get("name")));
            if (!exists) {
                mikrotikClient.disconnect();
                createMikrotikHotspotUser(session);
                loginMikrotikHotspotUser(session);
            }
        } catch (Exception e) {
            log.error("[MikroTik] Failed to check user for MAC {}: {}",
                    session.getMacAddress(), e.getMessage());
        } finally {
            try { mikrotikClient.disconnect(); } catch (Exception ignored) {}
        }
    }

    // ── MikroTik: remove hotspot user ─────────────────────────────────────
    private void removeMikrotikUser(HotspotSession session) {
        try {
            connectToDevice(session.getDevice());
            if (!radiusOnlyMode) {
                mikrotikClient.executeCommand("/ip/hotspot/user/print",
                        "?name=" + session.getMacAddress())
                        .stream()
                        .map(u -> u.get(".id"))
                        .filter(id -> id != null)
                        .forEach(id -> mikrotikClient.executeCommand(
                                "/ip/hotspot/user/remove", "=.id=" + id));
            }

            // Also disconnect active session on MikroTik
            mikrotikClient.executeCommand("/ip/hotspot/active/print",
                    "?mac-address=" + session.getMacAddress())
                    .stream()
                    .map(u -> u.get(".id"))
                    .filter(id -> id != null)
                    .forEach(id -> mikrotikClient.executeCommand(
                            "/ip/hotspot/active/remove", "=.id=" + id));

            log.info("[MikroTik] Removed user — MAC: {} on {}",
                    session.getMacAddress(), session.getDevice().getName());
        } catch (Exception e) {
            log.error("[MikroTik] Failed to remove user for MAC {}: {}",
                    session.getMacAddress(), e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    /**
     * Drops a device's active hotspot login on its router, by MAC. For a device whose access has
     * ended when the router did not accept the RADIUS disconnect. True when the router answered.
     */
    public boolean removeActiveByMac(Long routerId, String normalizedMac) {
        NetworkDevice device = routerId == null ? null : deviceRepository.findById(routerId).orElse(null);
        if (device == null || normalizedMac == null) {
            return false;
        }
        try {
            connectToDevice(device);
            mikrotikClient.executeCommand("/ip/hotspot/active/print", "?mac-address=" + normalizedMac)
                    .stream()
                    .map(u -> u.get(".id"))
                    .filter(id -> id != null)
                    .forEach(id -> mikrotikClient.executeCommand("/ip/hotspot/active/remove", "=.id=" + id));
            log.info("[MikroTik] Removed active login for MAC {} on {}", normalizedMac, device.getName());
            return true;
        } catch (Exception e) {
            log.warn("[MikroTik] Could not remove active login for MAC {} on {}: {}", normalizedMac, device.getName(),
                    e.getMessage());
            return false;
        } finally {
            try { mikrotikClient.disconnect(); } catch (Exception ignored) {}
        }
    }

    private void queueMikrotikUserRemoval(HotspotSession session) {
        // runs for the session's company, whoever expired it (scheduler, portal, staff)
        mikrotikCleanupExecutor.submit(TenantTaskDecorator.forCompany(
                session.getCompanyId(), "job:hotspot-mikrotik-cleanup", () -> removeMikrotikUser(session)));
    }

    // ── Connect to MikroTik device ────────────────────────────────────────
    private void connectToDevice(NetworkDevice device) {
        String password = routerCredentialService.decryptWithFallback(device.getPassword(), newCipher -> {
            device.setPassword(newCipher);
            deviceRepository.save(device);
        });
        mikrotikClient.connect(device.getIpAddress(), device.getPort(),
                device.getUsername(), password);
    }

    /**
     * CNA SAFEGUARD — resolve the physical hardware MAC for a client IP.
     *
     * iOS/Android Captive Network Assistant (WebSheet) often strips the
     * `mac`/`ip` query params the MikroTik redirect injects; the frontend then
     * submits 00:00:00:00:00:00 + empty IP. The router is the authoritative
     * source: `/ip/hotspot/host` binds every DHCP client IP to its physical
     * MAC. Query it over TCP 8728 and return the real MAC (normalized to the
     * `AA:BB:CC:DD:EE:FF` form) when found.
     */
    private Optional<String> resolvePhysicalMacFromRouter(NetworkDevice device, String clientIp) {
        if (device == null || clientIp == null || clientIp.isBlank()) {
            return Optional.empty();
        }
        try {
            connectToDevice(device);
            try {
                // RouterOS sentence query: `/ip/hotspot/host/print ?address=<ip>`
                List<Map<String, String>> hosts = mikrotikClient.executeCommand(
                        "/ip/hotspot/host/print", "?address=" + clientIp.trim());
                if (hosts != null && !hosts.isEmpty()) {
                    String rawMac = hosts.get(0).get("mac-address");
                    if (rawMac != null && !rawMac.isBlank() && !"00:00:00:00:00:00".equals(rawMac)) {
                        String normalized = MacUtils.normalize(rawMac);
                        log.info("[CNA-Safeguard] Resolved physical MAC {} for IP {} on router {}",
                                normalized, clientIp, device.getName());
                        return Optional.of(normalized);
                    }
                }
                log.warn("[CNA-Safeguard] No hotspot host row for IP {} on router {}",
                        clientIp, device.getName());
            } finally {
                mikrotikClient.disconnect();
            }
        } catch (Exception e) {
            log.warn("[CNA-Safeguard] Could not resolve physical MAC on router {}: {}",
                    device.getName(), e.getMessage());
        }
        return Optional.empty();
    }

    // ── Public device discovery (Phase 5 / C-12) ───────────────────────────
    /**
     * Lists DHCP leases on the serving MikroTik with masked MACs for the
     * captive-portal "Pick a nearby device" flow. The caller's lease IP must
     * fall inside an active MikroTik hotspot/VLAN subnet; otherwise the
     * request is rejected so a random internet host cannot enumerate router
     * ARP/DHCP tables.
     */
    public List<NearbyDeviceResponse> getNearbyDevices(String clientIp) {
        NetworkDevice device = resolveDeviceStrictly(clientIp)
                .orElseThrow(() -> new ApiException(
                        "Could not resolve your hotspot device. Discovery is restricted to the local wireless network.",
                        HttpStatus.FORBIDDEN));
        try {
            connectToDevice(device);
            try {
                List<Map<String, String>> leases = mikrotikClient.executeCommand("/ip/dhcp-server/lease/print");
                List<NearbyDeviceResponse> result = new ArrayList<>();
                if (leases != null) {
                    for (Map<String, String> lease : leases) {
                        String mac = lease.get("mac-address");
                        if (mac == null || mac.isBlank() || "00:00:00:00:00:00".equals(mac)) {
                            continue;
                        }
                        result.add(NearbyDeviceResponse.builder()
                                .hostname(sanitizeHost(lease.get("host-name")))
                                .macAddress(maskMac(mac))
                                .interfaceName(lease.get("server"))
                                .address(lease.get("address"))
                                .expiresAfter(lease.get("expires-after"))
                                .build());
                    }
                }
                return result;
            } finally {
                mikrotikClient.disconnect();
            }
        } catch (ApiException apiex) {
            throw apiex;
        } catch (Exception e) {
            log.warn("[Hotspot] Nearby device discovery failed on {}: {}",
                    device.getName(), e.getMessage());
            throw new ApiException("Device discovery unavailable", HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    /** A bound DHCP lease with its full MAC. Internal: anonymous callers only ever get it masked. */
    public record RouterLease(Long routerId, String macAddress, String hostname, String address) {
    }

    /**
     * Bound DHCP leases on the router serving a portal caller, for the TV device picker.
     * The caller's own lease is left out. A signed portal router is enough on its own:
     * phone captive browsers often drop the {@code ip} the redirect carried.
     */
    public List<RouterLease> leasesForPortalCaller(String clientIp) {
        boolean noIp = clientIp == null || clientIp.isBlank();
        // The signed router id is proof of the router; the caller is then proven to be on it by
        // holding one of its leases (below). That does not depend on hotspot_subnet, which routers
        // linked by ZTP before 19 Oct do not have: the subnet check refused every one of them.
        Optional<NetworkDevice> signed = signedPortalRouter();
        NetworkDevice device = (signed.isPresent() ? signed : noIp ? Optional.<NetworkDevice>empty()
                : resolveDeviceStrictly(clientIp))
                .orElseThrow(() -> {
                    log.warn("[Hotspot] Lease discovery refused: no signed router and no router for client {}", clientIp);
                    return new ApiException(
                            "Could not resolve your hotspot device. Discovery is restricted to the local wireless network.",
                            HttpStatus.FORBIDDEN);
                });
        List<RouterLease> leases;
        try {
            leases = readBoundLeases(device);
        } catch (Exception e) {
            log.warn("[Hotspot] Lease discovery failed on {}: {}", device.getName(), e.getMessage());
            throw new ApiException("Device discovery unavailable", HttpStatus.SERVICE_UNAVAILABLE);
        }
        if (signed.isPresent() && !noIp && leases.stream().noneMatch(l -> clientIp.trim().equals(l.address()))) {
            log.warn("[Hotspot] Lease discovery refused on {}: client {} holds no lease there", device.getName(), clientIp);
            throw new ApiException("Could not resolve your hotspot device. Discovery is restricted to the local wireless network.",
                    HttpStatus.FORBIDDEN);
        }
        return leases.stream()
                .filter(lease -> noIp || !clientIp.trim().equals(lease.address()))
                .toList();
    }

    /** Whether the router currently holds a lease for this MAC; empty when the router could not be asked. */
    public Optional<Boolean> macHasLeaseOn(Long routerId, String normalizedMac) {
        if (routerId == null || normalizedMac == null) {
            return Optional.empty();
        }
        try {
            NetworkDevice device = deviceRepository.findById(routerId).orElse(null);
            if (device == null) {
                return Optional.empty();
            }
            return Optional.of(readBoundLeases(device).stream().anyMatch(l -> normalizedMac.equals(l.macAddress())));
        } catch (Exception e) {
            log.info("[Hotspot] Could not check lease for {} on router {}: {}", normalizedMac, routerId, e.getMessage());
            return Optional.empty();
        }
    }

    private List<RouterLease> readBoundLeases(NetworkDevice device) throws Exception {
        connectToDevice(device);
        try {
            List<Map<String, String>> leases = mikrotikClient.executeCommand("/ip/dhcp-server/lease/print");
            List<RouterLease> result = new ArrayList<>();
            if (leases != null) {
                for (Map<String, String> lease : leases) {
                    String status = lease.get("status");
                    if (status != null && !"bound".equalsIgnoreCase(status)) {
                        continue;
                    }
                    String mac;
                    try {
                        mac = MacUtils.normalize(lease.get("mac-address"));
                    } catch (RuntimeException invalid) {
                        continue;
                    }
                    if ("00:00:00:00:00:00".equals(mac)) {
                        continue;
                    }
                    result.add(new RouterLease(device.getId(), mac, sanitizeHost(lease.get("host-name")),
                            lease.get("address")));
                }
            }
            return result;
        } finally {
            mikrotikClient.disconnect();
        }
    }

    /**
     * Makes the router try MAC login again for a device that was just paid for. The hotspot
     * tries it when a host first appears, so an unauthorized host row is removed and the
     * device's next packet recreates it. An authorized or bypassed host is left alone.
     * Best effort: the device also gets in by reconnecting to the Wi-Fi.
     */
    public void retryMacLogin(Long routerId, String normalizedMac) {
        if (routerId == null || normalizedMac == null || normalizedMac.isBlank()) {
            return;
        }
        try {
            NetworkDevice device = deviceRepository.findById(routerId).orElse(null);
            if (device == null) {
                return;
            }
            connectToDevice(device);
            try {
                List<Map<String, String>> hosts = mikrotikClient.executeCommand(
                        "/ip/hotspot/host/print", "?mac-address=" + normalizedMac);
                if (hosts == null) {
                    return;
                }
                for (Map<String, String> host : hosts) {
                    String id = host.get(".id");
                    if (id == null || "true".equalsIgnoreCase(host.get("authorized"))
                            || "true".equalsIgnoreCase(host.get("bypassed"))) {
                        continue;
                    }
                    mikrotikClient.executeCommand("/ip/hotspot/host/remove", "=.id=" + id);
                    log.info("[Hotspot] Cleared unauthorized host {} on {} so MAC login is retried",
                            normalizedMac, device.getName());
                }
            } finally {
                mikrotikClient.disconnect();
            }
        } catch (Exception e) {
            log.info("[Hotspot] MAC login retry for {} on router {} skipped: {}", normalizedMac, routerId, e.getMessage());
        }
    }

    /** Strip control characters and cap length of a DHCP hostname before exposure. */
    private String sanitizeHost(String raw) {
        if (raw == null || raw.isBlank()) return "home-device";
        String cleaned = raw.replaceAll("[\\p{Cntrl}]", "").trim();
        return cleaned.isEmpty() ? "home-device" : cleaned.substring(0, Math.min(cleaned.length(), 50));
    }

    /** Strict resolver — never falls back to "first active MikroTik" (C-12). */
    private Optional<NetworkDevice> resolveDeviceStrictly(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return Optional.empty();
        }
        Optional<NetworkDevice> signed = signedPortalRouter();
        if (signed.isPresent()) {
            // the caller must still be a client of that router
            return signed.filter(device -> isHotspotClientOf(device, clientIp));
        }
        List<NetworkDevice> candidates =
                deviceRepository.findActiveMikrotikCandidatesByIpPrefix(subnetPrefix(clientIp));
        for (NetworkDevice d : candidates) {
            if (d.getHotspotSubnet() != null && isIpInSubnet(clientIp, d.getHotspotSubnet())) {
                return Optional.of(d);
            }
            if (subnetPrefix(clientIp).equals(subnetPrefix(d.getIpAddress()))) {
                return Optional.of(d);
            }
        }
        return Optional.empty();
    }

    /** Mask a MAC for public display: only the OUI prefix stays visible (EE:4A:09:••:••:••). */
    /** Slim, anonymous-safe view of a voucher (critic #2). */
    public PublicVoucherResponse toPublicVoucherResponse(HotspotSession s) {
        HotspotSessionResponse full = toSessionResponse(s);
        boolean unbound = isUnboundVoucherSentinel(s.getMacAddress(), s.getVoucherCode());
        // waiting for its first sign-in (seconds away once the portal signs the device in):
        // the customer is told the end the package will have, not the deadline to start it
        boolean waiting = Boolean.TRUE.equals(s.getAwaitsFirstSignIn());
        long packageMinutes = packageSeconds(s) / 60;
        return PublicVoucherResponse.builder()
                .voucherCode(s.getVoucherCode())
                .voucherState(full.getVoucherState())
                .sessionStatus(full.getSessionStatus())
                .expiresAt(waiting ? ApiTime.fromEat(BusinessTime.nowEat().plusSeconds(packageSeconds(s))) : full.getExpiresAt())
                .minutesRemaining(waiting ? packageMinutes : full.getMinutesRemaining())
                .packageName(full.getPackageName())
                .packageValidityLabel(full.getPackageValidityLabel())
                .packageSpeedLabel(full.getPackageSpeedLabel())
                .maskedMacAddress(unbound ? null : maskMac(s.getMacAddress()))
                .paymentOutcome(paymentOutcomeFor(s, full.getSessionStatus()))
                .build();
    }

    /**
     * While a purchase is still waiting, what M-Pesa has answered for its latest payment
     * attempt. The session itself stays PENDING when a payment fails (the customer may pay
     * again), so without this the portal would keep waiting for a prompt that will never be
     * answered. Null while M-Pesa has not answered, and for anything that is not waiting.
     */
    private String paymentOutcomeFor(HotspotSession session, String sessionStatus) {
        if (session.getId() == null || !"PENDING".equalsIgnoreCase(sessionStatus)) {
            return null;
        }
        return triggerPaymentRepository.findFirstBySessionIdOrderByUpdatedAtDesc(session.getId())
                .map(TriggerPayment::getStatus)
                .map(HotspotSessionService::paymentOutcomeCategory)
                .orElse(null);
    }

    /** Maps the stored M-Pesa answer ("FAILED: <ResultDesc>") to a category safe to show anyone. */
    static String paymentOutcomeCategory(String paymentStatus) {
        if (paymentStatus == null || !paymentStatus.toUpperCase().startsWith("FAILED")) {
            return null;
        }
        String reason = paymentStatus.toLowerCase();
        if (reason.contains("cannot be reached") || reason.contains("ds timeout")) {
            return "UNREACHABLE";
        }
        if (reason.contains("cancelled") || reason.contains("canceled")) {
            return "CANCELLED";
        }
        if (reason.contains("no response") || reason.contains("timed out") || reason.contains("timeout")) {
            return "NO_RESPONSE";
        }
        if (reason.contains("insufficient") || reason.contains("balance")) {
            return "INSUFFICIENT_FUNDS";
        }
        if (reason.contains("pin")) {
            return "WRONG_PIN";
        }
        return "FAILED";
    }

    private String maskMac(String mac) {
        if (mac == null) {
            return null;
        }
        String normalized = mac.trim().toUpperCase().replace("-", ":");
        if (!normalized.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}")) {
            return "••:••:••:••:••:••";
        }
        String[] octets = normalized.split(":");
        return octets[0] + ":" + octets[1] + ":" + octets[2] + ":••:••:••";
    }

    // ── Resolve which MikroTik device serves this client ──────────────────
    // The serving router decides the tenant (company/station), the router_id
    // dimension and where the auto-login is sent, so it must never be guessed.
    // Order: RouterOS identity from the portal → a UNIQUE client-IP match → the
    // only active MikroTik (single-router deployments) → fail closed.
    /**
     * Serving-router resolution for other captive-portal flows (TV device verify),
     * with exactly the hotspot rules below. Throws 503 when the router cannot be
     * identified unambiguously; callers decide whether to fall back.
     */
    public NetworkDevice resolveServingDeviceForPortal(String routerIdentity, String clientIp) {
        return resolveServingDevice(routerIdentity, clientIp);
    }

    /**
     * As above, for a caller whose {@code clientIp} is the address the server saw (the site's
     * public address, behind the router's NAT): a signed router is checked against
     * {@code hotspotIp}, the device's address on the hotspot from the router redirect.
     */
    public NetworkDevice resolveServingDeviceForPortal(String routerIdentity, String clientIp, String hotspotIp) {
        Optional<NetworkDevice> signed = signedPortalRouter();
        if (signed.isPresent()) {
            checkPortalHost(signed.get(), hotspotIp);
            return signed.get();
        }
        return resolveServingDevice(routerIdentity, clientIp);
    }

    /** The router proven by the portal's signed router id (PortalRouterFilter), when one was sent. */
    private Optional<NetworkDevice> signedPortalRouter() {
        return PortalRouterContext.current().flatMap(router -> deviceRepository.findById(router.deviceId()));
    }

    private boolean isHotspotClientOf(NetworkDevice device, String clientIp) {
        return (device.getHotspotSubnet() != null && isIpInSubnet(clientIp, device.getHotspotSubnet()))
                || subnetPrefix(clientIp).equals(subnetPrefix(device.getIpAddress()));
    }

    /**
     * Host check (blueprint 6.4): a client that names a router must be on that router's
     * hotspot network. LOG records a mismatch, ENFORCE refuses it. A request without a
     * client IP (stripped by the phone's captive-portal browser) cannot be checked.
     */
    private void checkPortalHost(NetworkDevice router, String clientIp) {
        if ("OFF".equalsIgnoreCase(portalHostCheck) || clientIp == null || clientIp.isBlank()
                || isHotspotClientOf(router, clientIp)) {
            return;
        }
        log.warn("HOTSPOT_HOST_MISMATCH router={} (id={}) subnet={} clientIp={}", router.getName(), router.getId(),
                router.getHotspotSubnet(), clientIp);
        if ("ENFORCE".equalsIgnoreCase(portalHostCheck)) {
            throw new ApiException("Your device is not connected to this Wi-Fi hotspot. Please reconnect and try again.",
                    HttpStatus.FORBIDDEN);
        }
    }

    /** One line per distinct router/reason: the routers that still need their signed login page. */
    private void logLegacyRouterResolution(String via, NetworkDevice device) {
        String key = via + ":" + (device == null ? "none" : device.getId());
        if (LEGACY_RESOLUTIONS.size() < 500 && LEGACY_RESOLUTIONS.add(key)) {
            log.info("HOTSPOT_LEGACY_ROUTER_RESOLUTION via={} router={} company={}", via,
                    device == null ? null : device.getName(), device == null ? null : device.getCompanyId());
        }
    }

    private NetworkDevice resolveServingDevice(String routerIdentity, String clientIp) {
        Optional<NetworkDevice> signed = signedPortalRouter();
        if (signed.isPresent()) {
            checkPortalHost(signed.get(), clientIp);
            return signed.get();
        }
        NetworkDevice legacy = resolveServingDeviceLegacy(routerIdentity, clientIp);
        logLegacyRouterResolution(routerIdentity != null && !routerIdentity.isBlank() ? "identity" : "client-ip", legacy);
        return legacy;
    }

    /** Before the signed router id: RouterOS identity name, then client IP. Retired with hotspot.router-id.mode=REQUIRE. */
    private NetworkDevice resolveServingDeviceLegacy(String routerIdentity, String clientIp) {
        if (routerIdentity != null && !routerIdentity.isBlank()) {
            List<NetworkDevice> byIdentity = deviceRepository
                    .findByActiveTrueAndDeviceTypeIgnoreCaseAndNameIgnoreCase("MIKROTIK", routerIdentity.trim());
            if (byIdentity.size() == 1) {
                return byIdentity.get(0);
            }
            throw deviceResolutionFailure(byIdentity.isEmpty()
                    ? "no active MikroTik in network_device is named '" + routerIdentity.trim() + "'"
                    : "several active MikroTik rows are named '" + routerIdentity.trim() + "'", byIdentity);
        }

        if (clientIp != null && !clientIp.isBlank()) {
            List<NetworkDevice> byIp = deviceRepository.findActiveMikrotikCandidatesByIpPrefix(subnetPrefix(clientIp))
                    .stream()
                    .filter(d -> (d.getHotspotSubnet() != null && isIpInSubnet(clientIp, d.getHotspotSubnet()))
                            || subnetPrefix(clientIp).equals(subnetPrefix(d.getIpAddress())))
                    .toList();
            if (byIp.size() == 1) {
                return byIp.get(0);
            }
            if (byIp.size() > 1) {
                return fallbackOrFail("client IP " + clientIp + " matches several routers' hotspot subnets", byIp);
            }
        }

        List<NetworkDevice> allActive = deviceRepository.findByActiveTrueAndDeviceTypeIgnoreCase("MIKROTIK");
        if (allActive.size() == 1) {
            return allActive.get(0);
        }
        return fallbackOrFail("client IP " + clientIp + " matches no router and no routerIdentity was sent", allActive);
    }

    private NetworkDevice fallbackOrFail(String reason, List<NetworkDevice> candidates) {
        if (allowFirstActiveDeviceFallback && !candidates.isEmpty()) {
            NetworkDevice first = candidates.stream()
                    .min(java.util.Comparator.comparing(NetworkDevice::getId))
                    .orElseThrow();
            log.warn("[Hotspot] {} — legacy fallback to lowest-id router {} (id={}). Tenant attribution may be wrong.",
                    reason, first.getName(), first.getId());
            return first;
        }
        throw deviceResolutionFailure(reason, candidates);
    }

    private ApiException deviceResolutionFailure(String reason, List<NetworkDevice> candidates) {
        String listed = candidates.stream()
                .map(d -> d.getName() + "(id=" + d.getId() + ", company=" + d.getCompanyId()
                        + ", ip=" + d.getIpAddress() + ", subnet=" + d.getHotspotSubnet() + ")")
                .collect(Collectors.joining(", "));
        log.error("[Hotspot] Serving router resolution FAILED — {}. candidates=[{}]", reason, listed);
        return new ApiException("Hotspot payment service could not identify your Wi-Fi router. "
                + "Please reconnect to the hotspot and try again, or contact support.",
                HttpStatus.SERVICE_UNAVAILABLE);
    }

    /**
     * Router a batch is minted on, always inside the caller's company (and station,
     * when one is in scope). An explicit deviceId locks the batch to that router and
     * must be an active MikroTik of that company; otherwise the lowest-id active
     * MikroTik in scope is used. No global fallback: a tenant without a matching
     * router must never get vouchers stamped on another tenant's router.
     */
    private NetworkDevice resolveManualVoucherDevice(String companyId, String stationId, Long deviceId) {
        if (deviceId != null) {
            return deviceRepository.findById(deviceId)
                    .filter(d -> Boolean.TRUE.equals(d.getActive()) && isMikrotikDevice(d))
                    .filter(d -> companyId.equalsIgnoreCase(d.getCompanyId()))
                    .filter(d -> stationId == null || stationId.equals(d.getStationId()))
                    .orElseThrow(() -> new CodedApiException(NO_ROUTER_IN_SCOPE,
                            "Router " + deviceId + " is not an active MikroTik of company " + companyId
                                    + (stationId != null ? " station " + stationId : "") + ".",
                            HttpStatus.BAD_REQUEST));
        }
        List<NetworkDevice> candidates = stationId != null
                ? deviceRepository.findByActiveTrueAndStationIdAndCompanyId(stationId, companyId)
                : deviceRepository.findByActiveTrueAndCompanyId(companyId);
        return candidates.stream()
                .filter(this::isMikrotikDevice)
                .filter(d -> companyId.equalsIgnoreCase(d.getCompanyId()))
                .min(java.util.Comparator.comparing(NetworkDevice::getId,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .orElseThrow(() -> new CodedApiException(NO_ROUTER_IN_SCOPE,
                        "No active MikroTik router found for company " + companyId
                                + (stationId != null ? " station " + stationId : "")
                                + ". Add or activate a router before minting vouchers.",
                        HttpStatus.BAD_REQUEST));
    }

    private boolean isMikrotikDevice(NetworkDevice device) {
        return device != null
                && device.getDeviceType() != null
                && "MIKROTIK".equalsIgnoreCase(device.getDeviceType());
    }

    public static final String HOTSPOT_TENANT_MISMATCH = "HOTSPOT_TENANT_MISMATCH";

    /**
     * Tenant for the anonymous captive-portal package catalog (#17). Same sources
     * the payment path trusts, in the same order: the RouterOS identity the portal
     * sends ({@code routerIdentity}, unique active MikroTik by name) → the client's
     * hotspot IP (strict subnet match, no fallback) → the portal-declared
     * {@code companyId}. A router-derived company that disagrees with the declared
     * one is 400 {@code HOTSPOT_TENANT_MISMATCH}. Empty when nothing resolves.
     */
    @Transactional(readOnly = true)
    public Optional<String> resolvePortalCompanyId(String routerIdentity, String clientIp, String requestedCompanyId) {
        String deviceCompany = PortalRouterContext.current()
                .map(router -> blankToNull(router.companyCode()))
                .orElse(null);
        if (deviceCompany == null && routerIdentity != null && !routerIdentity.isBlank()) {
            List<NetworkDevice> byIdentity = deviceRepository
                    .findByActiveTrueAndDeviceTypeIgnoreCaseAndNameIgnoreCase("MIKROTIK", routerIdentity.trim());
            if (byIdentity.size() == 1) {
                deviceCompany = blankToNull(byIdentity.get(0).getCompanyId());
            }
        }
        if (deviceCompany == null && clientIp != null && !clientIp.isBlank()) {
            // Same rule as resolveServingDevice: only a UNIQUE subnet match identifies
            // the router; an ambiguous IP (overlapping 10.x pools) is ignored.
            List<NetworkDevice> byIp = deviceRepository.findActiveMikrotikCandidatesByIpPrefix(subnetPrefix(clientIp))
                    .stream()
                    .filter(d -> (d.getHotspotSubnet() != null && isIpInSubnet(clientIp, d.getHotspotSubnet()))
                            || subnetPrefix(clientIp).equals(subnetPrefix(d.getIpAddress())))
                    .toList();
            if (byIp.size() == 1) {
                deviceCompany = blankToNull(byIp.get(0).getCompanyId());
            }
        }
        String requested = blankToNull(requestedCompanyId);
        if (deviceCompany != null && requested != null && !deviceCompany.equalsIgnoreCase(requested)) {
            throw new CodedApiException(HOTSPOT_TENANT_MISMATCH,
                    "The captive portal company does not match the connected router", HttpStatus.BAD_REQUEST);
        }
        return Optional.ofNullable(deviceCompany != null ? deviceCompany : requested);
    }

    /**
     * The router a portal request comes from, by the same evidence as
     * {@link #resolvePortalCompanyId}: the signed router id, else a unique RouterOS identity,
     * else a unique hotspot-subnet match. Empty when none of them names exactly one router.
     */
    public Optional<Long> resolvePortalRouterId(String routerIdentity, String clientIp) {
        Optional<Long> signed = PortalRouterContext.current().map(PortalRouterContext.Router::deviceId);
        if (signed.isPresent()) {
            return signed;
        }
        if (routerIdentity != null && !routerIdentity.isBlank()) {
            List<NetworkDevice> byIdentity = deviceRepository
                    .findByActiveTrueAndDeviceTypeIgnoreCaseAndNameIgnoreCase("MIKROTIK", routerIdentity.trim());
            if (byIdentity.size() == 1) {
                return Optional.of(byIdentity.get(0).getId());
            }
        }
        if (clientIp != null && !clientIp.isBlank()) {
            List<NetworkDevice> byIp = deviceRepository.findActiveMikrotikCandidatesByIpPrefix(subnetPrefix(clientIp))
                    .stream()
                    .filter(d -> (d.getHotspotSubnet() != null && isIpInSubnet(clientIp, d.getHotspotSubnet()))
                            || subnetPrefix(clientIp).equals(subnetPrefix(d.getIpAddress())))
                    .toList();
            if (byIp.size() == 1) {
                return Optional.of(byIp.get(0).getId());
            }
        }
        return Optional.empty();
    }

    private String getDeviceName(HotspotSession session) {
        return session.getDevice() != null ? session.getDevice().getName() : null;
    }

    private List<HotspotSession> findPendingSessionsForPayment(String payerPhone, UUID paymentId) {
        if (paymentId != null) {
            Optional<TriggerPayment> payment = triggerPaymentRepository.findById(paymentId);
            if (payment.isPresent() && payment.get().getSessionId() != null) {
                return sessionRepository.findById(payment.get().getSessionId())
                        .filter(session -> "PENDING".equals(session.getSessionStatus()))
                        .map(List::of)
                        .orElseGet(List::of);
            }
        }
        return sessionRepository.findPendingByPayerPhone(payerPhone);
    }

    private Optional<HotspotSession> resolveAccountingSession(String username, String callingStationId) {
        Optional<HotspotSession> byUsername = resolveAccountingSession(username);
        if (byUsername.isPresent()) {
            return byUsername;
        }
        // The accounting username is not always a resolvable identifier: the NAS emits short
        // hex (e.g. "1F9D6236") or vendor strings that are neither voucher, phone nor a
        // 12-hex MAC, so MacUtils.normalize throws and cleanMac stays null. The calling
        // station id is the real MAC and is the key FreeRADIUS records it under, so retry
        // on it before giving up -- otherwise the byte counters are lost.
        String mac = safeNormalizeMac(callingStationId);
        if (mac == null) {
            return Optional.empty();
        }
        // ACTIVE sessions only, most recent first. A MAC is not a unique user -- it roams
        // across subscribers and across tenants' hotspots -- so an unrestricted lookup could
        // attach this subscriber's bytes to another company's session, and a Stop record
        // would then mark that unrelated session DISCONNECTED.
        return sessionRepository.findActiveSessionsByMacAddress(mac)
                .stream()
                .findFirst();
    }

    private Optional<HotspotSession> resolveAccountingSession(String username) {
        String identifier = username == null ? null : username.trim();
        String cleanMac = null;
        if (identifier != null && !identifier.isBlank()) {
            cleanMac = safeNormalizeMac(identifier);
            if (cleanMac != null) {
                identifier = cleanMac;
            }
            String phone = PhoneUtil.normalizePhone(identifier);
            if (phone != null && !phone.isBlank()) {
                identifier = phone;
            }
        }
        List<HotspotSession> candidates = sessionRepository.findSessionsByAccountingIdentifier(identifier, cleanMac);
        // A MAC (or phone) login can belong to two running purchases: one running and a newer one
        // queued behind it. Its records belong to the running one until it ends; otherwise the
        // queued one would start while the first still covers the device.
        LocalDateTime now = BusinessTime.nowEat();
        return candidates.stream()
                .filter(c -> "ACTIVE".equals(c.getSessionStatus()) && !Boolean.TRUE.equals(c.getAwaitsFirstSignIn())
                        && c.getExpiresAt() != null && c.getExpiresAt().isAfter(now))
                .findFirst()
                .or(() -> candidates.stream().findFirst());
    }

    /**
     * Returns the colon-formatted MAC, or null when the value is absent or not a
     * 12-hex MAC. Never throws: a malformed identifier must not abort the row.
     */
    private static String safeNormalizeMac(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return MacUtils.normalize(value);
        } catch (IllegalArgumentException ex) {
            log.debug("[Hotspot-Accounting] Not a MAC address, skipping MAC match: {}", value);
            return null;
        }
    }

    private Long parseLongOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @PreDestroy
    void shutdownCleanupExecutor() {
        mikrotikCleanupExecutor.shutdown();
    }

    // ── Check if an IP belongs to a subnet (e.g. 10.5.50.5 in 10.5.50.0/24)
    private boolean isIpInSubnet(String ip, String subnet) {
        try {
            String[] parts = subnet.split("/");
            if (parts.length < 1) return false;
            String subnetIp = parts[0];
            // For /24 subnets — match first 3 octets
            String clientPrefix = ip.substring(0, ip.lastIndexOf('.'));
            String subnetPrefix = subnetIp.substring(0, subnetIp.lastIndexOf('.'));
            return clientPrefix.equals(subnetPrefix);
        } catch (Exception e) {
            return false;
        }
    }

    private String subnetPrefix(String ip) {
        if (ip == null) return "";
        int lastDot = ip.lastIndexOf('.');
        return lastDot > 0 ? ip.substring(0, lastDot) : ip;
    }

    // ── Save MAC history ──────────────────────────────────────────────────
    private void saveMacHistory(String phone, String mac, String deviceName, String deviceType) {
        try {
            // one row per company: a device that buys from two companies has a row in each
            java.util.UUID company = com.ikonex.ibs_api.platform.tenancy.TenantContext.current()
                    .filter(binding -> binding.scope() == com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope.TENANT)
                    .map(com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding::tenantId)
                    .orElse(null);
            Optional<DeviceMacHistory> existing = company != null
                    ? macHistoryRepository.findByPhoneNumberAndMacAddressAndTenantId(phone, mac, company)
                    : macHistoryRepository.findFirstByPhoneNumberAndMacAddressOrderByLastUsedAtDesc(phone, mac);
            if (existing.isPresent()) {
                DeviceMacHistory h = existing.get();
                h.setTimesUsed(h.getTimesUsed() + 1);
                h.setLastUsedAt(LocalDateTime.now());
                if (deviceName != null) h.setDeviceName(deviceName);
                macHistoryRepository.save(h);
            } else {
                DeviceMacHistory h = new DeviceMacHistory();
                h.setPhoneNumber(phone);
                h.setMacAddress(mac);
                h.setDeviceName(deviceName);
                h.setDeviceType(deviceType != null ? deviceType : "WIFI");
                macHistoryRepository.save(h);
            }
        } catch (Exception e) {
            log.warn("[Hotspot] Failed to save MAC history: {}", e.getMessage());
        }
    }

    // ── Duration resolution ───────────────────────────────────────────────
    private int resolveDurationHours(NetPackage pkg) {
        return resolveDurationHoursFromSeconds(resolveDurationSeconds(pkg));
    }

    private long resolveDurationSeconds(NetPackage pkg) {
        if (pkg.getValidityValue() == null) return 24L * 3600L;
        long value = pkg.getValidityValue();
        if (pkg.getValidityType() == null) return value * 3600L;
        return switch (pkg.getValidityType().trim().toLowerCase()) {
            case "min", "minute", "minutes" -> value * 60L;
            case "hour", "hours" -> value * 3600L;
            case "day", "days" -> value * 86_400L;
            case "week", "weeks" -> value * 7L * 86_400L;
            case "month", "months" -> value * 30L * 86_400L;
            default -> value * 3600L;
        };
    }

    private int resolveDurationHoursFromSeconds(long seconds) {
        return Math.max(1, (int) Math.ceil(seconds / 3600.0));
    }

    // ── Bandwidth profile resolution ──────────────────────────────────────
    private String resolveBandwidthProfile(NetPackage pkg) {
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

    private Integer resolveConcurrentUserLimit(NetPackage pkg) {
        Integer capacity = pkg.getMaxDevices();
        return capacity != null && capacity > 0 ? capacity : 1;
    }

    private Integer resolveConcurrentUserLimit(HotspotSession session) {
        if (session.getPackageId() != null) {
            return netPackageRepository.findById(session.getPackageId())
                    .map(this::resolveConcurrentUserLimit)
                    .orElseGet(() -> resolveStoredConcurrentUserLimit(session));
        }
        return resolveStoredConcurrentUserLimit(session);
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

    private Integer resolveStoredConcurrentUserLimit(HotspotSession session) {
        Integer limit = session.getConcurrentUserLimit();
        return limit != null && limit > 0 ? limit : 1;
    }

    private String normalizeStatus(String status) {
        return status == null || status.isBlank() ? null : status.trim().toUpperCase();
    }

    private String normalizeVoucherState(String voucherState) {
        if (voucherState == null || voucherState.isBlank()) {
            return null;
        }
        String normalized = voucherState.trim().toUpperCase();
        if ("ALL".equals(normalized)
                || "UNUSED".equals(normalized)
                || "USED".equals(normalized)
                || "EXPIRED".equals(normalized)
                || "VOID".equals(normalized)
                || "PENDING".equals(normalized)
                || "FAILED".equals(normalized)) {
            return normalized;
        }
        throw new ApiException("Unsupported voucherState: " + voucherState, HttpStatus.BAD_REQUEST);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public String deriveVoucherStateForTest(HotspotSession session) {
        return deriveVoucherState(session);
    }

    public String generateVoucherCodeForTest() {
        return generateVoucherCode();
    }

    private String deriveVoucherState(HotspotSession session) {
        String status = session.getSessionStatus() == null ? "" : session.getSessionStatus().trim().toUpperCase();
        return switch (status) {
            case "EXPIRED" -> "EXPIRED";
            case "DISCONNECTED", "REVOKED" -> "VOID";
            case "PENDING" -> "PENDING";
            case "FAILED" -> "FAILED";
            case "ACTIVE" -> {
                boolean unbound = isUnboundVoucherSentinel(session.getMacAddress(), session.getVoucherCode());
                yield session.getRedeemedAt() == null && unbound ? "UNUSED" : "USED";
            }
            default -> "FAILED";
        };
    }

    private boolean isUnboundVoucherSentinel(String macAddress, String voucherCode) {
        if (macAddress == null || macAddress.isBlank()) {
            return true;
        }
        String mac = macAddress.trim();
        if (ZERO_MAC_ADDRESS.equalsIgnoreCase(mac)) {
            return true;
        }
        // Minting stores the voucher code as a MAC placeholder. Codes come from two
        // generators (8-hex and the configurable VOUCHER_ALPHABET/prefix one), so
        // equality alone identifies the sentinel; a real MAC never equals a code.
        return voucherCode != null && mac.equalsIgnoreCase(voucherCode);
    }

    private long countStatus(Long deviceId, String clientPhone, String status) {
        if (deviceId != null && clientPhone != null && !clientPhone.isBlank()) {
            return sessionRepository.count(sessionSearchSpec(clientPhone, deviceId, status, null, null, null, null));
        }
        if (deviceId != null) {
            return sessionRepository.countByDeviceIdAndSessionStatus(deviceId, status);
        }
        if (clientPhone != null && !clientPhone.isBlank()) {
            return sessionRepository.countByClientPhoneAndSessionStatus(clientPhone, status);
        }
        return sessionRepository.countBySessionStatus(status);
    }

    private long toLong(Object value) {
        if (value == null) return 0L;
        if (value instanceof Long longValue) return longValue;
        if (value instanceof BigInteger bigInteger) return bigInteger.longValue();
        if (value instanceof Number number) return number.longValue();
        return 0L;
    }

    // ── Response mappers ──────────────────────────────────────────────────
    public HotspotSessionResponse toSessionResponse(HotspotSession s) {
        HotspotSessionResponse r = new HotspotSessionResponse();
        r.setSessionId(s.getId());
        r.setMacAddress(s.getMacAddress());
        r.setClientPhone(s.getClientPhone());
        r.setPayerPhone(s.getPayerPhone());
        r.setPackageName(s.getPackageName());
        r.setAmountPaid(s.getAmountPaid() == null ? null : s.getAmountPaid().setScale(2, RoundingMode.HALF_UP));
        r.setSessionStatus(s.getSessionStatus());
        r.setStartedAt(ApiTime.fromEat(s.getStartedAt()));
        r.setExpiresAt(ApiTime.fromEat(s.getExpiresAt()));
        r.setCreatedAt(ApiTime.fromEat(s.getCreatedAt()));
        r.setMpesaReference(s.getMpesaReference());
        r.setVoucherCode(s.getVoucherCode());
        r.setConcurrentUserLimit(s.getConcurrentUserLimit());
        r.setIpAddress(s.getIpAddress());
        r.setDataUploadedBytes(s.getDataUploadedBytes() != null ? s.getDataUploadedBytes() : 0L);
        r.setDataDownloadedBytes(s.getDataDownloadedBytes() != null ? s.getDataDownloadedBytes() : 0L);
        r.setRedeemedAt(ApiTime.fromEat(s.getRedeemedAt()));
        r.setCreatedAt(ApiTime.fromEat(s.getCreatedAt()));
        r.setVoucherBatchId(s.getVoucherBatchId());
        r.setVoucherType(s.getVoucherType() != null ? s.getVoucherType() : "PAID");
        r.setVoucherState(deriveVoucherState(s));
        r.setPackageSpeedLabel(resolvePackageSpeedLabel(s));
        r.setPackageValidityLabel(resolvePackageValidityLabel(s));
        r.setPackageCurrencyAmount(formatCurrencyAmount(s.getAmountPaid()));
        // DB timestamps are EAT wall clock, so "now" must be too (not the JVM zone).
        LocalDateTime nowEat = BusinessTime.nowEat();
        LocalDateTime durationEnd = s.getEndedAt() != null ? s.getEndedAt() : nowEat;
        if (s.getStartedAt() != null) {
            r.setDurationSeconds(Math.max(0, ChronoUnit.SECONDS.between(s.getStartedAt(), durationEnd)));
        }
        r.setStationId(s.getStationId());
        r.setCompanyId(s.getCompanyId());
        if (s.getExpiresAt() != null && "ACTIVE".equals(s.getSessionStatus())) {
            r.setMinutesRemaining(Math.max(0,
                     ChronoUnit.MINUTES.between(nowEat, s.getExpiresAt())));
        }
        return r;
    }

    private String resolvePackageSpeedLabel(HotspotSession session) {
        if (session.getBandwidthProfile() != null && !session.getBandwidthProfile().isBlank()) {
            return session.getBandwidthProfile();
        }
        return session.getPackageId() == null ? null : netPackageRepository.findById(session.getPackageId())
                .map(this::resolveBandwidthProfile)
                .orElse(null);
    }

    private String resolvePackageValidityLabel(HotspotSession session) {
        if (session.getPackageId() != null) {
            Optional<NetPackage> pkg = netPackageRepository.findById(session.getPackageId());
            if (pkg.isPresent() && pkg.get().getValidityValue() != null && pkg.get().getValidityType() != null) {
                return pkg.get().getValidityValue() + " " + titleCase(pkg.get().getValidityType());
            }
        }
        if (session.getDurationHours() == null) {
            return null;
        }
        if (session.getDurationHours() % 24 == 0) {
            long days = session.getDurationHours() / 24L;
            return days + (days == 1 ? " Day" : " Days");
        }
        return session.getDurationHours() + (session.getDurationHours() == 1 ? " Hour" : " Hours");
    }

    private String formatCurrencyAmount(BigDecimal amount) {
        BigDecimal safe = amount != null ? amount : BigDecimal.ZERO;
        synchronized (KSH_FORMAT) {
            return "Ksh " + KSH_FORMAT.format(safe);
        }
    }

    private String titleCase(String value) {
        if (value == null || value.isBlank()) {
            return value;
        }
        String trimmed = value.trim().toLowerCase();
        return trimmed.substring(0, 1).toUpperCase() + trimmed.substring(1);
    }

    private SavedDeviceResponse toSavedDeviceResponse(DeviceMacHistory h) {
        SavedDeviceResponse r = new SavedDeviceResponse();
        r.setId(h.getId());
        r.setMacAddress(h.getMacAddress());
        r.setDeviceName(h.getDeviceName());
        r.setDeviceType(h.getDeviceType());
        r.setLastUsedAt(h.getLastUsedAt() != null ? h.getLastUsedAt().toString() : null);
        r.setTimesUsed(h.getTimesUsed());
        return r;
    }
}
