package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.entity.*;
import com.ikonex.ibs_api.networkdevice.repository.*;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    // ── STEP 1: Initiate payment — create PENDING session ─────────────────

    @Transactional
    public HotspotSession initiateSession(HotspotPaymentRequest request) {

        // Use existing NetPackage
        NetPackage pkg = netPackageRepository.findById(request.getPackageId())
                .orElseThrow(() -> new ApiException(
                        "Package not found: " + request.getPackageId(), HttpStatus.NOT_FOUND));

        if (!Boolean.TRUE.equals(pkg.getActiveStatus())) {
            throw new ApiException("Package is inactive", HttpStatus.BAD_REQUEST);
        }

        // MAC resolution:
        // TV/fixed: user manually enters macAddress
        // WiFi/mobile: clientMac captured silently from MikroTik redirect URL by frontend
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

        // Resolve MikroTik device from client IP subnet
        NetworkDevice device = resolveDeviceFromIp(request.getClientIp());

        // Cancel any stale PENDING sessions for this MAC
        sessionRepository.findPendingByPayerPhone(request.getPhone())
                .stream()
                .filter(s -> mac.equals(s.getMacAddress()))
                .forEach(s -> { s.setSessionStatus("FAILED"); sessionRepository.save(s); });

        // Build duration in hours from NetPackage validity
        int durationHours = resolveDurationHours(pkg);

        // Build MikroTik bandwidth profile from package speed fields
        String bandwidthProfile = resolveBandwidthProfile(pkg);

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
        session.setAmountPaid(pkg.getPrice());
        session.setSessionStatus("PENDING");
        session.setStartedAt(LocalDateTime.now());

        HotspotSession saved = sessionRepository.save(session);

        // Trigger STK push to payer phone
        try {
            mpesaService.initiateStkPush(
                    request.getPhone(),
                    pkg.getPrice().toBigInteger().toString(),
                    pkg.getPackageName()
            );
            log.info("[Hotspot] STK push sent to: {}", request.getPhone());
        } catch (Exception e) {
            log.error("[Hotspot] STK push failed for phone {}: {}", request.getPhone(), e.getMessage());
        }

        // Save MAC to history for quick-select on next visit
        saveMacHistory(request.getPhone(), mac,
                "TV".equals(pkg.getPackageCategory()) ? "TV Device" : null,
                pkg.getPackageCategory());

        log.info("[Hotspot] PENDING session — MAC: {}, phone: {}, package: {}, hours: {}",
                mac, request.getPhone(), pkg.getPackageName(), durationHours);

        return saved;
    }

    // ── STEP 2: Activate session — called from M-Pesa callback ────────────

    @Transactional
    public HotspotSession activateSession(String payerPhone,
                                          String mpesaReference,
                                          BigDecimal amount) {

        List<HotspotSession> pending = sessionRepository.findPendingByPayerPhone(payerPhone);

        if (pending.isEmpty()) {
            log.warn("[Hotspot] Callback received but no PENDING session for phone: {}", payerPhone);
            throw new RuntimeException("No pending session found for phone: " + payerPhone);
        }

        HotspotSession session = pending.get(0);
        session.setSessionStatus("ACTIVE");
        session.setMpesaReference(mpesaReference);
        session.setAmountPaid(amount);
        session.setStartedAt(LocalDateTime.now());
        session.setExpiresAt(LocalDateTime.now().plusHours(session.getDurationHours()));

        sessionRepository.save(session);

        createMikrotikHotspotUser(session);

        log.info("[Hotspot] Session ACTIVATED — MAC: {}, ref: {}, expires: {}",
                session.getMacAddress(), mpesaReference, session.getExpiresAt());

        return session;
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

            log.info("[Hotspot] Reconnection — MAC: {}, {} min remaining", mac, minutesLeft);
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
        removeMikrotikUser(session);
        log.info("[Hotspot] Session disconnected — MAC: {}", session.getMacAddress());
    }

    // ── Expire sessions (called by scheduler) ─────────────────────────────

    @Transactional
    public void expireOldSessions() {
        sessionRepository.findSessionsExpiringSoon(LocalDateTime.now())
                .forEach(session -> {
                    session.setSessionStatus("EXPIRED");
                    session.setEndedAt(LocalDateTime.now());
                    sessionRepository.save(session);
                    removeMikrotikUser(session);
                    log.info("[Hotspot] Session EXPIRED — MAC: {}", session.getMacAddress());
                });
    }

    // ── MikroTik operations ───────────────────────────────────────────────

    private void createMikrotikHotspotUser(HotspotSession session) {
        try {
            connectToDevice(session.getDevice());
            mikrotikClient.executeCommand(
                    "/ip/hotspot/user/add",
                    "=name=" + session.getMacAddress(),
                    "=password=" + session.getMacAddress(),
                    "=profile=" + session.getBandwidthProfile(),
                    "=mac-address=" + session.getMacAddress(),
                    "=comment=session-" + session.getId()
            );
            log.info("[MikroTik] Hotspot user created for MAC: {}", session.getMacAddress());
        } catch (Exception e) {
            log.error("[MikroTik] Failed to create hotspot user for MAC {}: {}",
                    session.getMacAddress(), e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    private void ensureMikrotikUserExists(HotspotSession session) {
        try {
            connectToDevice(session.getDevice());
            List<Map<String, String>> users = mikrotikClient.executeCommand(
                    "/ip/hotspot/user/print", "?name=" + session.getMacAddress());
            boolean exists = users.stream()
                    .anyMatch(u -> session.getMacAddress().equals(u.get("name")));
            if (!exists) createMikrotikHotspotUser(session);
        } catch (Exception e) {
            log.error("[MikroTik] Failed to check user for MAC {}: {}",
                    session.getMacAddress(), e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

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
        } catch (Exception e) {
            log.error("[MikroTik] Failed to remove user for MAC {}: {}",
                    session.getMacAddress(), e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    private void connectToDevice(NetworkDevice device) {
        String password = aesEncryptionUtil.decrypt(device.getPassword());
        mikrotikClient.connect(device.getIpAddress(), device.getPort(),
                device.getUsername(), password);
    }

 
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

   
    private int resolveDurationHours(NetPackage pkg) {
        if (pkg.getValidityValue() == null) return 24; // default 1 day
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

    
    private String resolveBandwidthProfile(NetPackage pkg) {
        if (pkg.getRateLimit() != null && !pkg.getRateLimit().isBlank()) {
            return pkg.getRateLimit();
        }
        if (pkg.getSpeedUpload() != null && pkg.getSpeedDownload() != null) {
            String unit = pkg.getBandwidthType() != null ? pkg.getBandwidthType().toLowerCase() : "mbps";
            String suffix = unit.contains("k") ? "K" : "M";
            return pkg.getSpeedUpload() + suffix + "/" + pkg.getSpeedDownload() + suffix;
        }
        return "default";
    }

  
    private NetworkDevice resolveDeviceFromIp(String clientIp) {
        List<NetworkDevice> devices = deviceRepository.findByActiveTrue();
        if (devices.size() == 1) return devices.get(0);
        if (clientIp != null) {
            String clientSubnet = subnetPrefix(clientIp);
            for (NetworkDevice d : devices) {
                if (clientSubnet.equals(subnetPrefix(d.getIpAddress()))) return d;
            }
        }
        throw new RuntimeException("Cannot determine MikroTik device for IP: " + clientIp);
    }

    private String subnetPrefix(String ip) {
        if (ip == null) return "";
        int lastDot = ip.lastIndexOf('.');
        return lastDot > 0 ? ip.substring(0, lastDot) : ip;
    }

    private String normalizeMac(String mac) {
        if (mac == null) return null;
        return mac.trim().toUpperCase().replace("-", ":");
    }

   
    private HotspotSessionResponse toSessionResponse(HotspotSession s) {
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