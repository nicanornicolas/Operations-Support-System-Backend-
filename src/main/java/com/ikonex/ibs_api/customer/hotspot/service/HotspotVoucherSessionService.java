package com.ikonex.ibs_api.customer.hotspot.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.hotspot.dto.ActiveUsersResponse;
import com.ikonex.ibs_api.customer.hotspot.dto.HotspotSessionResponse;
import com.ikonex.ibs_api.customer.hotspot.dto.PaymentStatusResponse;
import com.ikonex.ibs_api.customer.hotspot.dto.VoucherAuthRequest;
import com.ikonex.ibs_api.customer.hotspot.integration.HotspotMikrotikIntegration;
import com.ikonex.ibs_api.customer.hotspot.model.HotspotVoucherCode;
import com.ikonex.ibs_api.customer.hotspot.model.HotspotVoucherSession;
import com.ikonex.ibs_api.customer.hotspot.repository.HotspotVoucherSessionRepository;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotVoucherSessionService {

    private final HotspotVoucherSessionRepository sessionRepository;
    private final HotspotVoucherService voucherService;
    private final HotspotMikrotikIntegration mikrotikIntegration;
    private final NetworkDeviceRepository deviceRepository;
    private final TriggerPaymentRepository triggerPaymentRepository;

    @Value("${hotspot.api-server-ip:192.168.1.70}")
    private String apiServerIp;

    @Transactional
    public HotspotSessionResponse authenticateVoucher(VoucherAuthRequest request) {
        String code = request.getCode().toUpperCase();

        HotspotVoucherCode voucher = voucherService.findByCode(code)
                .orElseThrow(() -> new ApiException("Invalid voucher code", HttpStatus.NOT_FOUND));

        if (voucher.getExpiresAt() != null && voucher.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new ApiException("Voucher has expired", HttpStatus.BAD_REQUEST);
        }

        int maxUsers = voucher.getNoOfUsers() != null
                ? voucher.getNoOfUsers()
                : voucher.getHotspotPackage().getNoOfUsers();

        NetworkDevice device = resolveDevice(request.getDeviceId());
        long dbActive = sessionRepository.countByVoucherCodeAndStatus(code, "ACTIVE");
        int mtActive = countActiveSessionsForVoucher(device, code);
        long activeCount = Math.max(dbActive, mtActive);
        if (activeCount >= maxUsers) {
            throw new ApiException("Maximum concurrent users reached for this voucher", HttpStatus.FORBIDDEN);
        }

        if (!Boolean.TRUE.equals(voucher.getIsUsed())) {
            voucherService.markAsUsed(voucher);
        }

        HotspotVoucherSession session = HotspotVoucherSession.builder()
                .voucherCode(code)
                .macAddress(request.getMacAddress())
                .ipAddress(request.getIpAddress())
                .expiresAt(voucher.getExpiresAt())
                .status("ACTIVE")
                .deviceId(device.getId())
                .build();

        HotspotVoucherSession saved = sessionRepository.save(session);

        String profile = voucher.getHotspotPackage().getSpeedProfile();
        mikrotikIntegration.ensureHotspotUser(
                device, code, code, profile, maxUsers, "Session-" + saved.getId()
        );
        try {
            mikrotikIntegration.loginUser(
                    device, code, code, request.getIpAddress(), request.getMacAddress()
            );
        } catch (Exception e) {
            log.warn("[Hotspot-Session] User created but auto-login pending for {}: {}", code, e.getMessage());
        }

        log.info("[Hotspot-Session] Voucher {} authenticated — active {}/{} on {}",
                code, activeCount + 1, maxUsers, device.getName());

        return HotspotSessionResponse.builder()
                .id(saved.getId())
                .voucherCode(code)
                .status(saved.getStatus())
                .startedAt(saved.getStartedAt())
                .expiresAt(saved.getExpiresAt())
                .message("Successfully authenticated")
                .build();
    }

    public ActiveUsersResponse getActiveUsers() {
        NetworkDevice device = resolveDevice(null);
        List<Map<String, String>> mtActive = mikrotikIntegration.getActiveSessions(device);

        Map<String, Integer> perVoucher = new HashMap<>();
        for (Map<String, String> session : mtActive) {
            String user = session.get("user");
            if (user != null && !user.isBlank()) {
                perVoucher.merge(user.toUpperCase(), 1, Integer::sum);
            }
        }

        sessionRepository.findByStatus("ACTIVE").stream()
                .filter(s -> s.getExpiresAt() == null || s.getExpiresAt().isAfter(LocalDateTime.now()))
                .map(s -> s.getVoucherCode().toUpperCase())
                .distinct()
                .forEach(code -> {
                    int dbCount = (int) sessionRepository.countByVoucherCodeAndStatus(code, "ACTIVE");
                    perVoucher.merge(code, dbCount, Math::max);
                });

        int total = perVoucher.values().stream().mapToInt(Integer::intValue).sum();
        return ActiveUsersResponse.builder()
                .totalUsers(total)
                .perVoucher(perVoucher)
                .build();
    }

    public PaymentStatusResponse getPaymentStatus(Integer paymentId) {
        TriggerPayment payment = triggerPaymentRepository.findByIdxno(paymentId)
                .orElseThrow(() -> new ApiException("Payment not found", HttpStatus.NOT_FOUND));

        if (Boolean.TRUE.equals(payment.getIssuccessfull()) && payment.getVoucherCode() != null) {
            return PaymentStatusResponse.builder()
                    .paymentId(paymentId)
                    .paid(true)
                    .voucherCode(payment.getVoucherCode())
                    .message("Payment successful")
                    .build();
        }

        if (Boolean.FALSE.equals(payment.getIssuccessfull()) && payment.getVoucherCode() == null) {
            return PaymentStatusResponse.builder()
                    .paymentId(paymentId)
                    .paid(false)
                    .message("Waiting for M-Pesa payment...")
                    .build();
        }

        return PaymentStatusResponse.builder()
                .paymentId(paymentId)
                .paid(Boolean.TRUE.equals(payment.getIssuccessfull()))
                .voucherCode(payment.getVoucherCode())
                .message(Boolean.TRUE.equals(payment.getIssuccessfull()) ? "Payment successful" : "Payment pending")
                .build();
    }

    @Transactional
    public void expireSessions() {
        List<HotspotVoucherSession> expired = sessionRepository.findByStatusAndExpiresAtBefore("ACTIVE", LocalDateTime.now());

        for (HotspotVoucherSession session : expired) {
            session.setStatus("EXPIRED");
            sessionRepository.save(session);

            if (session.getDeviceId() != null) {
                deviceRepository.findById(session.getDeviceId()).ifPresent(device -> {
                    try {
                        mikrotikIntegration.disconnectActiveSession(
                                device, session.getVoucherCode(), session.getMacAddress()
                        );
                    } catch (Exception e) {
                        log.warn("[Hotspot-Session] Failed to disconnect expired session {}: {}",
                                session.getId(), e.getMessage());
                    }
                });
            }
        }
    }

    public List<HotspotSessionResponse> getSessionsByVoucher(String voucherCode) {
        return sessionRepository.findByVoucherCodeAndStatus(voucherCode.toUpperCase(), "ACTIVE").stream()
                .map(s -> HotspotSessionResponse.builder()
                        .id(s.getId())
                        .voucherCode(s.getVoucherCode())
                        .status(s.getStatus())
                        .startedAt(s.getStartedAt())
                        .expiresAt(s.getExpiresAt())
                        .build())
                .toList();
    }

    public void provisionGateway(Long deviceId, String portalUrl) {
        NetworkDevice device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new ApiException("Device not found", HttpStatus.NOT_FOUND));
        mikrotikIntegration.provisionHotspotGateway(device, portalUrl, apiServerIp);
    }

    private NetworkDevice resolveDevice(Long deviceId) {
        if (deviceId != null) {
            return deviceRepository.findById(deviceId)
                    .orElseThrow(() -> new ApiException("Device not found", HttpStatus.NOT_FOUND));
        }
        return deviceRepository.findByActiveTrue().stream()
                .filter(d -> "MIKROTIK".equalsIgnoreCase(d.getDeviceType()))
                .findFirst()
                .orElseThrow(() -> new ApiException("No active hotspot gateway found", HttpStatus.SERVICE_UNAVAILABLE));
    }

    private int countActiveSessionsForVoucher(NetworkDevice device, String voucherCode) {
        return (int) mikrotikIntegration.getActiveSessions(device).stream()
                .filter(s -> voucherCode.equalsIgnoreCase(s.get("user")))
                .count();
    }
}
