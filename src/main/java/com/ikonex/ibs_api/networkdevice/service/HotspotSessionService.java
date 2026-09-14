package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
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
import com.ikonex.ibs_api.networkdevice.util.RouterCredentialService;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotSessionService {

    /** The zero/placeholder MAC the frontend falls back to outside a router redirect. */
    private static final String ZERO_MAC_ADDRESS = "00:00:00:00:00:00";

    private final HotspotSessionRepository sessionRepository;
    private final DeviceMacHistoryRepository macHistoryRepository;
    private final NetworkDeviceRepository deviceRepository;
    private final RouterCredentialService routerCredentialService;
    private final MikrotikClient mikrotikClient;
    private final NetPackageRepository netPackageRepository;
    private final MpesaService mpesaService;
    private final HotspotRadiusService hotspotRadiusService;

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final ExecutorService mikrotikCleanupExecutor = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean timezoneLogged = new AtomicBoolean(false);

    @Value("${hotspot.radius.only:true}")
    private boolean radiusOnlyMode;

    @Value("${mikrotik.walled-garden.api-host:}")
    private String walledGardenApiHost;

    @Value("${mikrotik.walled-garden.extra-hosts:}")
    private List<String> walledGardenExtraHosts;

    @Value("${mpesa.trusted-cidrs:}")
    private List<String> mpesaTrustedCidrs;

    // ── STEP 1: Initiate payment — create PENDING session ─────────────────
    @Transactional(noRollbackFor = ApiException.class)
    public HotspotSession initiateSession(HotspotPaymentRequest request) {

        NetPackage pkg = netPackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException(
                        "Package not found: " + request.getPackageId(), HttpStatus.NOT_FOUND));

        if (!Boolean.TRUE.equals(pkg.getActiveStatus())) {
            throw new ApiException("Package is inactive", HttpStatus.BAD_REQUEST);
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
        String phone = PhoneUtil.normalizePhone(request.getPhone());
        if (phone == null || phone.isBlank()) {
            throw new ApiException("Phone number is required", HttpStatus.BAD_REQUEST);
        }

        // Resolve MikroTik device — uses subnet matching for multi-device setups
        NetworkDevice device = resolveDeviceFromIp(request.getClientIp());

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

        // Concurrent device limit validation check
        long activeCount = sessionRepository.countActiveSessionsForPhoneExcludingMac(
                phone, mac, LocalDateTime.now());

        int maxAllowed = pkg.getMaxDevices() != null ? pkg.getMaxDevices() : 1;
        if (activeCount + 1 > maxAllowed) {
            throw new ApiException("Concurrent device limit exceeded for this package. Max allowed: " + maxAllowed, HttpStatus.BAD_REQUEST);
        }

        // Cancel stale PENDING sessions for this MAC
        sessionRepository.markPendingSessionsFailedForPhoneAndMac(phone, mac);

        int durationHours = resolveDurationHours(pkg);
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
        session.setSessionTimeout((long) durationHours * 3600); // Convert hours to seconds
        session.setConcurrentUserLimit(resolveConcurrentUserLimit(pkg));
        session.setAmountPaid(pkg.getPrice());

        String sessionStationId = null;
        String sessionCompanyId = null;
        if (device != null) {
            sessionStationId = device.getStationId();
            sessionCompanyId = device.getCompanyId();
        }
        if (sessionStationId == null || sessionCompanyId == null) {
            com.ikonex.ibs_api.security.jwt.UserPrincipal currentUser = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
            if (currentUser != null) {
                if (sessionStationId == null) sessionStationId = currentUser.getStationId();
                if (sessionCompanyId == null) sessionCompanyId = currentUser.getCompanyId();
            }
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
                .build();
        payment = triggerPaymentRepository.save(payment);

        // Trigger STK push and persist CheckoutRequestID so callback routing is deterministic.
        try {
            String accountRef = "IBS_HOTSPOT_" + pkg.getIdxno();
            String transactionDesc = "Hotspot Internet Access";
            var stkResponse = mpesaService.initiateStkPush(
                    phone,
                    pkg.getPrice().toBigInteger().toString(),
                    accountRef,
                    transactionDesc,
                    sessionCompanyId
            );
            if (stkResponse != null && stkResponse.getCheckoutRequestID() != null && !stkResponse.getCheckoutRequestID().isBlank()) {
                payment.setCheckoutRequestId(stkResponse.getCheckoutRequestID());
                triggerPaymentRepository.save(payment);
            }
            log.info("[Hotspot] STK push sent to: {}", phone);
            if (stkResponse == null || !"0".equals(stkResponse.getResponseCode())
                    || stkResponse.getCheckoutRequestID() == null || stkResponse.getCheckoutRequestID().isBlank()) {
                payment.setStatus("INITIATION_FAILED");
                triggerPaymentRepository.save(payment);
                throw new ApiException("M-Pesa did not accept the STK push", HttpStatus.BAD_GATEWAY);
            }
            payment.setCheckoutRequestId(stkResponse.getCheckoutRequestID());
            payment.setStatus("PENDING_USER_PIN");
            triggerPaymentRepository.save(payment);
            log.info("[Hotspot] STK push sent to {} with CheckoutRequestID {}", phone, stkResponse.getCheckoutRequestID());
        } catch (Exception e) {
            if (!(e instanceof ApiException)) {
                payment.setStatus("INITIATION_FAILED");
                triggerPaymentRepository.save(payment);
            }
            log.error("[Hotspot] STK push failed for {}: {}", phone, e.getMessage());
            if (e instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new ApiException("Unable to initiate M-Pesa STK push", HttpStatus.BAD_GATEWAY);
        }

        saveMacHistory(phone, mac,
                "TV".equals(pkg.getPackageCategory()) ? "TV Device" : null,
                pkg.getPackageCategory());

        log.info("[Hotspot] PENDING session — MAC: {}, phone: {}, package: {}, device: {}, hours: {}",
                mac, phone, pkg.getPackageName(), device.getName(), durationHours);

        return saved;
    }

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

        List<HotspotSession> pending = sessionRepository.findPendingByPayerPhone(payerPhone);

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
            log.info("[Hotspot] Business timezone for expiry calc: {}", ZoneId.of("Africa/Nairobi"));
        }
        session.setExpiresAt(LocalDateTime.now(ZoneId.of("Africa/Nairobi")).plusHours(session.getDurationHours()));
        
        // Generate voucher code
        String voucherCode = generateVoucherCode();
        session.setVoucherCode(voucherCode);
        session.setConcurrentUserLimit(resolveConcurrentUserLimit(session));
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

    @Transactional
    public List<HotspotSession> createManualVouchers(ManualVoucherRequest request) {
        if (request.getPackageId() == null) {
            throw new ApiException("Package ID is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getCount() == null || request.getCount() < 1) {
            throw new ApiException("Voucher count must be at least 1", HttpStatus.BAD_REQUEST);
        }

        NetPackage pkg = netPackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException(
                        "Package not found: " + request.getPackageId(), HttpStatus.NOT_FOUND));

        if (!Boolean.TRUE.equals(pkg.getActiveStatus())) {
            throw new ApiException("Package is inactive", HttpStatus.BAD_REQUEST);
        }

        int durationHours = resolveDurationHours(pkg);
        String bandwidthProfile = resolveBandwidthProfile(pkg);
        Integer concurrentUserLimit = resolveConcurrentUserLimit(pkg);
        NetworkDevice device = resolveManualVoucherDevice(request);
        LocalDateTime now = BusinessTime.nowEat();

        List<HotspotSession> created = new ArrayList<>(request.getCount());
        for (int i = 0; i < request.getCount(); i++) {
            String voucherCode = generateUniqueVoucherCode();
            HotspotSession session = new HotspotSession();
            session.setDevice(device);
            session.setMacAddress(voucherCode);
            session.setClientPhone("MANUAL");
            session.setPayerPhone("MANUAL");
            session.setPackageId(pkg.getIdxno());
            session.setPackageName(pkg.getPackageName());
            session.setBandwidthProfile(bandwidthProfile);
            session.setDurationHours(durationHours);
            session.setSessionTimeout((long) durationHours * 3600);
            session.setConcurrentUserLimit(concurrentUserLimit);
            session.setAmountPaid(BigDecimal.ZERO);
            session.setSessionStatus("ACTIVE");
            session.setStartedAt(now);
            session.setExpiresAt(now.plusHours(durationHours));
            session.setVoucherCode(voucherCode);
            session.setStationId(resolveManualStationId(request, device));
            session.setCompanyId(resolveManualCompanyId(request, device));

            HotspotSession saved = sessionRepository.save(session);
            syncHotspotVoucherToRadius(saved);
            created.add(saved);
        }

        // Best-effort check for RADIUS configuration on MikroTik
        if (device != null) {
            try {
                connectToDevice(device);
                List<Map<String, String>> radiusPrint = mikrotikClient.executeCommand("/radius/print", "?service=hotspot");
                boolean hasRadiusService = radiusPrint.stream()
                        .anyMatch(r -> {
                            String service = r.get("service");
                            return service != null && service.contains("hotspot");
                        });

                List<Map<String, String>> hotspotPrint = mikrotikClient.executeCommand("/ip/hotspot/print");
                boolean useRadiusYes = hotspotPrint.stream()
                        .anyMatch(h -> "yes".equals(h.get("use-radius")));

                if (!hasRadiusService || !useRadiusYes) {
                    List<String> missing = new ArrayList<>();
                    if (!hasRadiusService) {
                        missing.add("RADIUS service=hotspot entry");
                    }
                    if (!useRadiusYes) {
                        missing.add("use-radius=yes");
                    }
                    log.warn("[Hotspot] WARNING — MikroTik '{}' may not have RADIUS enabled. Run POST /api/v1/hotspot/provision/radius/{} before manual vouchers will authenticate. Missing: {}",
                            device.getName(), device.getId(), String.join(", ", missing));
                }
            } catch (Exception e) {
                log.warn("[Hotspot] Failed to check RADIUS configuration on MikroTik device: {}", e.getMessage());
            } finally {
                try {
                    mikrotikClient.disconnect();
                } catch (Exception ignored) {}
            }
        }

        log.info("[Hotspot] Created {} manual vouchers for package: {}", created.size(), pkg.getPackageName());
        return created;
    }

    // ── Activate a voucher from the captive portal ───────────────────────
    @Transactional
    public HotspotSession activateVoucher(String voucherCode, String macAddress, String clientIp) {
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

        if (session.getExpiresAt() != null && session.getExpiresAt().isBefore(BusinessTime.nowEat())) {
            throw new ApiException("This voucher has already expired.", HttpStatus.GONE);
        }

        String macToBind = null;
        if (macAddress != null && !macAddress.isBlank() && !ZERO_MAC_ADDRESS.equals(macAddress.trim())) {
            try {
                macToBind = MacUtils.normalize(macAddress);
            } catch (IllegalArgumentException e) {
                throw new ApiException("Invalid MAC address format.", HttpStatus.BAD_REQUEST);
            }
        }

        // Re-bind guard — only bind a MAC to unbound manual-voucher sessions; a session already
        // carrying a real bound MAC (e.g. M-Pesa direct purchase) is owned by that device.
        String existingMac = session.getMacAddress();
        boolean isManualVoucherSentinel = existingMac == null
                || existingMac.isBlank()
                || ZERO_MAC_ADDRESS.equals(existingMac)
                || existingMac.equalsIgnoreCase(session.getVoucherCode());
        if (macToBind != null) {
            if (isManualVoucherSentinel) {
                session.setMacAddress(macToBind);
            } else if (!existingMac.equalsIgnoreCase(macToBind)) {
                log.warn("[Hotspot] Voucher hijacking attempt — code {} already bound to {} but requested by {}",
                        code, existingMac, macToBind);
                throw new ApiException("This voucher is already bound to another device.", HttpStatus.CONFLICT);
            }
        }

        syncHotspotVoucherToRadius(session, macToBind);

        if (!"ACTIVE".equals(status)) {
            session.setSessionStatus("ACTIVE");
        }
        if (clientIp != null && !clientIp.isBlank()) {
            session.setIpAddress(clientIp);
        }
        sessionRepository.save(session);

        try {
            loginHotspotUserByVoucher(session);
        } catch (Exception e) {
            log.warn("[Hotspot] Voucher activate auto-login failed for session {}: {}", session.getId(), e.getMessage());
        }

        log.info("[Hotspot] Voucher activated — code: {}, MAC: {}", code, macToBind);
        return session;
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

    private void syncHotspotVoucherToRadius(HotspotSession session) {
        syncHotspotVoucherToRadius(session, session.getMacAddress());
    }

    private void syncHotspotVoucherToRadius(HotspotSession session, String macToBind) {
        Optional<NetPackage> pkg = session.getPackageId() == null
                ? Optional.empty()
                : netPackageRepository.findById(session.getPackageId());
        hotspotRadiusService.createHotspotUsersBatch(List.of(new HotspotRadiusService.HotspotRadiusBatchRequest(
                session.getVoucherCode(),
                session.getBandwidthProfile(),
                session.getExpiresAt(),
                session.getConcurrentUserLimit(),
                macToBind != null ? macToBind : session.getMacAddress(),
                session.getClientPhone(),
                pkg.map(NetPackage::getIdleTimeoutSeconds).orElse(null),
                pkg.map(NetPackage::getDataCapMb).map(this::toIntegerDataCap).orElse(null),
                pkg.map(NetPackage::getLoginTimeWindow).orElse(null),
                pkg.map(NetPackage::getAcctInterimIntervalSeconds).orElse(null)
        )));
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
            
            // Configure hotspot to use RADIUS
            mikrotikClient.executeCommand("/ip/hotspot/set", "use-radius=yes");
            
            // Set RADIUS accounting
            mikrotikClient.executeCommand("/ip/hotspot/set", "accounting=yes");

            applyHotspotRadiusFixupCommands();
            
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
    public ReconnectResponse checkReconnect(String macAddress, String ipAddress) {
        String mac = MacUtils.normalize(macAddress);
        Optional<HotspotSession> activeSession =
                sessionRepository.findActiveSessionByMac(mac, LocalDateTime.now());

        ReconnectResponse response = new ReconnectResponse();

        if (activeSession.isPresent()) {
            HotspotSession session = activeSession.get();
            session.setIpAddress(ipAddress);
            sessionRepository.save(session);

            // force MikroTik login via RADIUS creds if session has voucherCode + real MAC+IP
            if (session.getVoucherCode() != null && session.getIpAddress() != null
                && session.getMacAddress() != null
                && !session.getMacAddress().equals(session.getVoucherCode())) {
                try {
                    connectToDevice(session.getDevice());
                    loginHotspotUserByVoucher(session);
                } catch (Exception e) {
                    log.warn("[Hotspot] Reconnect auto-login failed for voucher {}: {}", session.getVoucherCode(), e.getMessage());
                } finally {
                    try { mikrotikClient.disconnect(); } catch (Exception ignored) {}
                }
            }

            long minutesLeft = ChronoUnit.MINUTES.between(LocalDateTime.now(), session.getExpiresAt());
            response.setHasActiveSession(true);
            response.setMessage("Welcome back! You have " + minutesLeft + " minutes remaining.");
            response.setSession(toSessionResponse(session));

            log.info("[Hotspot] Reconnect — MAC: {}, {} min left", mac, minutesLeft);
        } else {
            response.setHasActiveSession(false);
            response.setMessage("No active session. Please purchase a package.");
        }

        return response;
    }

    // ── Get saved devices for quick-select ────────────────────────────────
    public List<SavedDeviceResponse> getSavedDevices(String phoneNumber) {
        return macHistoryRepository
                .findByPhoneNumberOrderByLastUsedAtDesc(PhoneUtil.normalizePhone(phoneNumber))
                .stream()
                .map(this::toSavedDeviceResponse)
                .collect(Collectors.toList());
    }

    public List<HotspotSessionResponse> getActiveSessions(Long deviceId) {
        List<HotspotSession> sessions;
        if (!com.ikonex.ibs_api.security.SecurityUtils.isSystemOrAdmin()) {
            com.ikonex.ibs_api.security.jwt.UserPrincipal user = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
            if (user != null && user.getStationId() != null && user.getCompanyId() != null) {
                sessions = sessionRepository.findByStationIdAndCompanyId(user.getStationId(), user.getCompanyId());
            } else {
                sessions = sessionRepository.findByDeviceIdOrderByCreatedAtDesc(deviceId);
            }
        } else {
            sessions = sessionRepository.findByDeviceIdOrderByCreatedAtDesc(deviceId);
        }
        return sessions.stream()
                .filter(s -> "ACTIVE".equals(s.getSessionStatus()))
                .map(this::toSessionResponse)
                .collect(Collectors.toList());
    }

    public Page<HotspotSessionResponse> searchSessions(String clientPhone,
                                                       Long deviceId,
                                                       String status,
                                                       LocalDateTime startDate,
                                                       LocalDateTime endDate,
                                                       Pageable pageable) {
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) {
            throw new ApiException("endDate cannot be before startDate", HttpStatus.BAD_REQUEST);
        }
        String stationId = null;
        String companyId = null;
        if (!com.ikonex.ibs_api.security.SecurityUtils.isSystemOrAdmin()) {
            com.ikonex.ibs_api.security.jwt.UserPrincipal user = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
            if (user != null) {
                stationId = user.getStationId();
                companyId = user.getCompanyId();
            }
        }
        return sessionRepository.findAll(sessionSearchSpec(clientPhone, deviceId, normalizeStatus(status),
                        startDate, endDate, stationId, companyId), pageable)
                .map(this::toSessionResponse);
    }

    public HotspotSessionStatsResponse getSessionStats(Long deviceId, String clientPhone) {
        long total = sessionRepository.count(sessionSearchSpec(clientPhone, deviceId, null, null, null, null, null));
        Object[] usage = normalizeUsageResult(sessionRepository.sumUsage(deviceId, clientPhone));
        return HotspotSessionStatsResponse.builder()
                .totalSessions(total)
                .activeSessions(countStatus(deviceId, clientPhone, "ACTIVE"))
                .completedSessions(countStatus(deviceId, clientPhone, "DISCONNECTED") + countStatus(deviceId, clientPhone, "EXPIRED"))
                .pendingSessions(countStatus(deviceId, clientPhone, "PENDING"))
                .failedSessions(countStatus(deviceId, clientPhone, "FAILED"))
                .totalUploadedBytes(toLong(usage[0]))
                .totalDownloadedBytes(toLong(usage[1]))
                .build();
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
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
    }

    // ── Get session history for a MAC ─────────────────────────────────────
    public List<HotspotSessionResponse> getSessionsByMac(String mac) {
        List<HotspotSession> sessions = sessionRepository.findByMacAddressOrderByCreatedAtDesc(MacUtils.normalize(mac));
        if (!com.ikonex.ibs_api.security.SecurityUtils.isSystemOrAdmin()) {
            com.ikonex.ibs_api.security.jwt.UserPrincipal user = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
            if (user != null && user.getStationId() != null && user.getCompanyId() != null) {
                sessions = sessions.stream()
                        .filter(s -> user.getStationId().equals(s.getStationId()) && user.getCompanyId().equals(s.getCompanyId()))
                        .collect(Collectors.toList());
            }
        }
        return sessions.stream()
                .map(this::toSessionResponse)
                .collect(Collectors.toList());
    }

    // ── Disconnect a session ──────────────────────────────────────────────
    @Transactional
    public void disconnectSession(Long sessionId) {
        HotspotSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new RuntimeException("Session not found: " + sessionId));
        session.setSessionStatus("DISCONNECTED");
        session.setEndedAt(LocalDateTime.now());
        sessionRepository.save(session);
        
        // Delete RADIUS user
        if (session.getVoucherCode() != null) {
            hotspotRadiusService.deleteHotspotUser(session.getVoucherCode(), session.getMacAddress(), session.getClientPhone());
            hotspotRadiusService.deleteHotspotUserWithPhoneAndMac(
                    session.getVoucherCode(),
                    session.getClientPhone(),
                    session.getMacAddress());
        }
        
        queueMikrotikUserRemoval(session);
        log.info("[Hotspot] Disconnected — MAC: {}", session.getMacAddress());
    }

    // ── Expire sessions (called by scheduler) ─────────────────────────────
    @Transactional
    public void expireOldSessions() {
        LocalDateTime now = BusinessTime.nowEat();
        sessionRepository.findSessionsExpiringSoon(now)
                .forEach(session -> {
                    session.setSessionStatus("EXPIRED");
                    session.setEndedAt(now);
                    sessionRepository.save(session);
                    
                    // Delete RADIUS user
                    if (session.getVoucherCode() != null) {
                        hotspotRadiusService.deleteHotspotUser(session.getVoucherCode(), session.getMacAddress(), session.getClientPhone());
                    }
                    
                    queueMikrotikUserRemoval(session);
                    log.info("[Hotspot] EXPIRED — MAC: {}", session.getMacAddress());
                });
    }

    @Transactional
    public void handleRadiusAccounting(HotspotAccountingRequest request) {
        if (request.getUsername() == null || request.getUsername().isBlank()) {
            throw new ApiException("RADIUS accounting username is required", HttpStatus.BAD_REQUEST);
        }

        HotspotSession session = sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(request.getUsername())
                .orElseThrow(() -> new ApiException("Hotspot session not found for voucher", HttpStatus.NOT_FOUND));

        if (request.getFramedIpAddress() != null && !request.getFramedIpAddress().isBlank()) {
            session.setIpAddress(request.getFramedIpAddress());
        }
        if (request.getCallingStationId() != null && !request.getCallingStationId().isBlank()) {
            session.setMacAddress(MacUtils.normalize(request.getCallingStationId()));
        }
        if (request.getAcctInputOctets() != null) {
            session.setDataUploadedBytes(request.getAcctInputOctets());
        }
        if (request.getAcctOutputOctets() != null) {
            session.setDataDownloadedBytes(request.getAcctOutputOctets());
        }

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
            if (!"ACTIVE".equals(session.getSessionStatus()) && session.getExpiresAt() != null
                    && session.getExpiresAt().isAfter(LocalDateTime.now())) {
                session.setSessionStatus("ACTIVE");
            }
        } else if ("Stop".equalsIgnoreCase(status)) {
            session.setSessionStatus("DISCONNECTED");
            session.setEndedAt(LocalDateTime.now());
        }

        sessionRepository.save(session);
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
            mikrotikClient.executeCommand("/ip/hotspot/user/print",
                    "?name=" + session.getMacAddress())
                    .stream()
                    .map(u -> u.get(".id"))
                    .filter(id -> id != null)
                    .forEach(id -> mikrotikClient.executeCommand(
                            "/ip/hotspot/user/remove", "=.id=" + id));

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

    private void queueMikrotikUserRemoval(HotspotSession session) {
        if (radiusOnlyMode) {
            return;
        }
        mikrotikCleanupExecutor.submit(() -> removeMikrotikUser(session));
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

    // ── Resolve which MikroTik device serves this client IP ───────────────
    // For single device — always returns that device
    // For multiple devices — matches client IP subnet to device hotspot subnet
    private NetworkDevice resolveDeviceFromIp(String clientIp) {
        if (clientIp != null) {
            List<NetworkDevice> candidates =
                    deviceRepository.findActiveMikrotikCandidatesByIpPrefix(subnetPrefix(clientIp));
            for (NetworkDevice d : candidates) {
                // Try hotspot subnet match first (most accurate)
                if (d.getHotspotSubnet() != null) {
                    if (isIpInSubnet(clientIp, d.getHotspotSubnet())) return d;
                }
                // Fallback — simple prefix match with device IP
                if (subnetPrefix(clientIp).equals(subnetPrefix(d.getIpAddress()))) return d;
            }
        }

        return deviceRepository.findFirstByActiveTrueAndDeviceTypeIgnoreCaseOrderByIdAsc("MIKROTIK")
                .map(device -> {
                    log.warn("[Hotspot] Could not match IP {} to a device — using first active MikroTik", clientIp);
                    return device;
                })
                .orElseThrow(() -> new RuntimeException("No active MikroTik devices found"));
    }

    private NetworkDevice resolveManualVoucherDevice(ManualVoucherRequest request) {
        if (request.getStationId() != null && !request.getStationId().isBlank()
                && request.getCompanyId() != null && !request.getCompanyId().isBlank()) {
            Optional<NetworkDevice> tenantDevice = deviceRepository
                    .findByActiveTrueAndStationIdAndCompanyId(request.getStationId(), request.getCompanyId())
                    .stream()
                    .filter(this::isMikrotikDevice)
                    .findFirst();
            if (tenantDevice.isPresent()) {
                return tenantDevice.get();
            }
        }

        return deviceRepository.findFirstByActiveTrueAndDeviceTypeIgnoreCaseOrderByIdAsc("MIKROTIK")
                .orElseThrow(() -> new ApiException("No active MikroTik device found for manual vouchers",
                        HttpStatus.NOT_FOUND));
    }

    private boolean isMikrotikDevice(NetworkDevice device) {
        return device != null
                && device.getDeviceType() != null
                && "MIKROTIK".equalsIgnoreCase(device.getDeviceType());
    }

    private String resolveManualStationId(ManualVoucherRequest request, NetworkDevice device) {
        if (request.getStationId() != null && !request.getStationId().isBlank()) {
            return request.getStationId();
        }
        return device != null ? device.getStationId() : null;
    }

    private String resolveManualCompanyId(ManualVoucherRequest request, NetworkDevice device) {
        if (request.getCompanyId() != null && !request.getCompanyId().isBlank()) {
            return request.getCompanyId();
        }
        return device != null ? device.getCompanyId() : null;
    }

    private String getDeviceName(HotspotSession session) {
        return session.getDevice() != null ? session.getDevice().getName() : null;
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
            Optional<DeviceMacHistory> existing =
                    macHistoryRepository.findByPhoneNumberAndMacAddress(phone, mac);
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
        if (pkg.getValidityValue() == null) return 24;
        int value = pkg.getValidityValue();
        if (pkg.getValidityType() == null) return value;
        return switch (pkg.getValidityType().toLowerCase()) {
            case "min"    -> Math.max(1, value / 60);
            case "hours"  -> value;
            case "days"   -> value * 24;
            case "weeks"  -> value * 24 * 7;
            case "months" -> value * 24 * 30;
            default       -> value;
        };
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
        r.setAmountPaid(s.getAmountPaid());
        r.setSessionStatus(s.getSessionStatus());
        r.setStartedAt(s.getStartedAt());
        r.setExpiresAt(s.getExpiresAt());
        r.setMpesaReference(s.getMpesaReference());
        r.setVoucherCode(s.getVoucherCode());
        r.setConcurrentUserLimit(s.getConcurrentUserLimit());
        r.setIpAddress(s.getIpAddress());
        r.setDataUploadedBytes(s.getDataUploadedBytes() != null ? s.getDataUploadedBytes() : 0L);
        r.setDataDownloadedBytes(s.getDataDownloadedBytes() != null ? s.getDataDownloadedBytes() : 0L);
        LocalDateTime durationEnd = s.getEndedAt() != null ? s.getEndedAt() : LocalDateTime.now();
        if (s.getStartedAt() != null) {
            r.setDurationSeconds(Math.max(0, ChronoUnit.SECONDS.between(s.getStartedAt(), durationEnd)));
        }
        r.setStationId(s.getStationId());
        r.setCompanyId(s.getCompanyId());
        if (s.getExpiresAt() != null && "ACTIVE".equals(s.getSessionStatus())) {
            r.setMinutesRemaining(Math.max(0,
                     ChronoUnit.MINUTES.between(LocalDateTime.now(), s.getExpiresAt())));
        }
        return r;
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
