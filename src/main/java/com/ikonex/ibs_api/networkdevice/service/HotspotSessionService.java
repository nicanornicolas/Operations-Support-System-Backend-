package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.entity.*;
import com.ikonex.ibs_api.networkdevice.repository.*;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotSessionService {

    private final HotspotSessionRepository sessionRepository;
    private final DeviceMacHistoryRepository macHistoryRepository;
    private final NetworkDeviceRepository deviceRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;
    private final NetPackageRepository netPackageRepository;
    private final MpesaService mpesaService;
    private final HotspotRadiusService hotspotRadiusService;

    private final TriggerPaymentRepository triggerPaymentRepository;

    @Value("${hotspot.radius.only:false}")
    private boolean radiusOnlyMode;

    // ── STEP 1: Initiate payment — create PENDING session ─────────────────
    @Transactional
    public HotspotSession initiateSession(HotspotPaymentRequest request) {

        NetPackage pkg = netPackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException(
                        "Package not found: " + request.getPackageId(), HttpStatus.NOT_FOUND));

        if (!Boolean.TRUE.equals(pkg.getActiveStatus())) {
            throw new ApiException("Package is inactive", HttpStatus.BAD_REQUEST);
        }

        // MAC resolution
        String mac;
        if (request.getMacAddress() != null && !request.getMacAddress().isBlank()) {
            mac = normalizeMac(request.getMacAddress());
        } else if (request.getClientMac() != null && !request.getClientMac().isBlank()) {
            mac = normalizeMac(request.getClientMac());
        } else {
            throw new ApiException(
                    "MAC address could not be determined. For TV packages please enter the device MAC.",
                    HttpStatus.BAD_REQUEST);
        }

        // Resolve MikroTik device — uses subnet matching for multi-device setups
        NetworkDevice device = resolveDeviceFromIp(request.getClientIp());

        // Cancel stale PENDING sessions for this MAC
        sessionRepository.findPendingByPayerPhone(request.getPhone())
                .stream()
                .filter(s -> mac.equals(s.getMacAddress()))
                .forEach(s -> { s.setSessionStatus("FAILED"); sessionRepository.save(s); });

        int durationHours = resolveDurationHours(pkg);
        String bandwidthProfile = resolveBandwidthProfile(pkg);

        // Ensure the bandwidth profile exists on the MikroTik
        ensureProfileExistsOnMikrotik(device, bandwidthProfile, pkg);

        HotspotSession session = new HotspotSession();
        session.setDevice(device);
        session.setMacAddress(mac);
        session.setIpAddress(request.getClientIp());
        session.setClientPhone(request.getPhone());
        session.setPayerPhone(request.getPhone());
        session.setPackageId(pkg.getIdxno());
        session.setPackageName(pkg.getPackageName());
        session.setBandwidthProfile(bandwidthProfile);
        session.setDurationHours(durationHours);
        session.setSessionTimeout((long) durationHours * 3600); // Convert hours to seconds
        session.setAmountPaid(pkg.getPrice());
        session.setSessionStatus("PENDING");
        session.setStartedAt(LocalDateTime.now());

        HotspotSession saved = sessionRepository.save(session);

        // Create TriggerPayment record so the callback can find and activate this session
        TriggerPayment payment = TriggerPayment.builder()
                .packageId(pkg.getIdxno().intValue())
                .customerNumber(request.getPhone())
                .paymentmode("mpesa")
                .issuccessfull(false)
                .build();
        triggerPaymentRepository.save(payment);

        // Trigger STK push
        try {
            mpesaService.initiateStkPush(
                    request.getPhone(),
                    pkg.getPrice().toBigInteger().toString(),
                    pkg.getPackageName()
            );
            log.info("[Hotspot] STK push sent to: {}", request.getPhone());
        } catch (Exception e) {
            log.error("[Hotspot] STK push failed for {}: {}", request.getPhone(), e.getMessage());
        }

        saveMacHistory(request.getPhone(), mac,
                "TV".equals(pkg.getPackageCategory()) ? "TV Device" : null,
                pkg.getPackageCategory());

        log.info("[Hotspot] PENDING session — MAC: {}, phone: {}, package: {}, device: {}, hours: {}",
                mac, request.getPhone(), pkg.getPackageName(), device.getName(), durationHours);

        return saved;
    }

    // ── STEP 2: Activate session — called from M-Pesa callback ────────────
    @Transactional
    public HotspotSession activateSession(String payerPhone,
                                          String mpesaReference,
                                          BigDecimal amount) {

        List<HotspotSession> pending = sessionRepository.findPendingByPayerPhone(payerPhone);

        if (pending.isEmpty()) {
            log.warn("[Hotspot] No PENDING session for phone: {}", payerPhone);
            throw new RuntimeException("No pending session found for phone: " + payerPhone);
        }

        HotspotSession session = pending.get(0);
        session.setSessionStatus("ACTIVE");
        session.setMpesaReference(mpesaReference);
        session.setAmountPaid(amount);
        session.setStartedAt(LocalDateTime.now());
        session.setExpiresAt(LocalDateTime.now().plusHours(session.getDurationHours()));
        
        // Generate voucher code
        String voucherCode = generateVoucherCode();
        session.setVoucherCode(voucherCode);

        sessionRepository.save(session);

        // Create RADIUS user for the voucher
        hotspotRadiusService.createHotspotUser(voucherCode, session.getBandwidthProfile(), session.getExpiresAt());

        // Conditionally auto-login only if not in RADIUS-only mode
        if (!radiusOnlyMode) {
            createMikrotikHotspotUser(session);
            loginMikrotikHotspotUser(session);
            log.info("[Hotspot] ACTIVATED (HYBRID) — MAC: {}, voucher: {}, ref: {}, expires: {}, device: {}",
                    session.getMacAddress(), voucherCode, mpesaReference,
                    session.getExpiresAt(), session.getDevice().getName());
        } else {
            log.info("[Hotspot] ACTIVATED (RADIUS-ONLY) — MAC: {}, voucher: {}, ref: {}, expires: {}, device: {}",
                    session.getMacAddress(), voucherCode, mpesaReference,
                    session.getExpiresAt(), session.getDevice().getName());
        }

        return session;
    }

    // ── Generate random voucher code ───────────────────────────────────────
    private String generateVoucherCode() {
        String uuid = UUID.randomUUID().toString().replace("-", "").toUpperCase();
        return uuid.substring(0, 8);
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
            
            log.info("[Hotspot-Radius] Provisioned RADIUS on MikroTik: {}", device.getName());
        } catch (Exception e) {
            log.error("[Hotspot-Radius] Failed to provision RADIUS on {}: {}", device.getName(), e.getMessage());
            throw new RuntimeException("Failed to provision RADIUS: " + e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    // ── STEP 3: Reconnection check ─────────────────────────────────────────
    public ReconnectResponse checkReconnect(String macAddress, String ipAddress) {
        String mac = normalizeMac(macAddress);
        Optional<HotspotSession> activeSession =
                sessionRepository.findActiveSessionByMac(mac, LocalDateTime.now());

        ReconnectResponse response = new ReconnectResponse();

        if (activeSession.isPresent()) {
            HotspotSession session = activeSession.get();
            session.setIpAddress(ipAddress);
            sessionRepository.save(session);

            ensureMikrotikUserExists(session);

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
                .findByPhoneNumberOrderByLastUsedAtDesc(phoneNumber)
                .stream()
                .map(this::toSavedDeviceResponse)
                .collect(Collectors.toList());
    }

    // ── Get active sessions (admin) ───────────────────────────────────────
    public List<HotspotSessionResponse> getActiveSessions(Long deviceId) {
        return sessionRepository.findByDeviceIdOrderByCreatedAtDesc(deviceId)
                .stream()
                .filter(s -> "ACTIVE".equals(s.getSessionStatus()))
                .map(this::toSessionResponse)
                .collect(Collectors.toList());
    }

    // ── Get session history for a MAC ─────────────────────────────────────
    public List<HotspotSessionResponse> getSessionsByMac(String mac) {
        return sessionRepository.findByMacAddressOrderByCreatedAtDesc(normalizeMac(mac))
                .stream()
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
            hotspotRadiusService.deleteHotspotUser(session.getVoucherCode());
        }
        
        removeMikrotikUser(session);
        log.info("[Hotspot] Disconnected — MAC: {}", session.getMacAddress());
    }

    // ── Expire sessions (called by scheduler) ─────────────────────────────
    @Transactional
    public void expireOldSessions() {
        sessionRepository.findSessionsExpiringSoon(LocalDateTime.now())
                .forEach(session -> {
                    session.setSessionStatus("EXPIRED");
                    session.setEndedAt(LocalDateTime.now());
                    sessionRepository.save(session);
                    
                    // Delete RADIUS user
                    if (session.getVoucherCode() != null) {
                        hotspotRadiusService.deleteHotspotUser(session.getVoucherCode());
                    }
                    
                    removeMikrotikUser(session);
                    log.info("[Hotspot] EXPIRED — MAC: {}", session.getMacAddress());
                });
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

    // ── Connect to MikroTik device ────────────────────────────────────────
    private void connectToDevice(NetworkDevice device) {
        String password = aesEncryptionUtil.decrypt(device.getPassword());
        mikrotikClient.connect(device.getIpAddress(), device.getPort(),
                device.getUsername(), password);
    }

    // ── Resolve which MikroTik device serves this client IP ───────────────
    // For single device — always returns that device
    // For multiple devices — matches client IP subnet to device hotspot subnet
    private NetworkDevice resolveDeviceFromIp(String clientIp) {
        List<NetworkDevice> devices = deviceRepository.findByActiveTrue()
                .stream()
                .filter(d -> "MIKROTIK".equalsIgnoreCase(d.getDeviceType()))
                .collect(Collectors.toList());

        if (devices.isEmpty()) {
            throw new RuntimeException("No active MikroTik devices found");
        }

        // Single device — just return it
        if (devices.size() == 1) return devices.get(0);

        // Multiple devices — match by hotspot subnet
        if (clientIp != null) {
            for (NetworkDevice d : devices) {
                // Try hotspot subnet match first (most accurate)
                if (d.getHotspotSubnet() != null) {
                    if (isIpInSubnet(clientIp, d.getHotspotSubnet())) return d;
                }
                // Fallback — simple prefix match with device IP
                if (subnetPrefix(clientIp).equals(subnetPrefix(d.getIpAddress()))) return d;
            }
        }

        // Last resort — return first active MikroTik
        log.warn("[Hotspot] Could not match IP {} to a device — using first active device", clientIp);
        return devices.get(0);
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

    // ── Normalize MAC address ─────────────────────────────────────────────
    private String normalizeMac(String mac) {
        if (mac == null) return null;
        return mac.trim().toUpperCase().replace("-", ":");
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