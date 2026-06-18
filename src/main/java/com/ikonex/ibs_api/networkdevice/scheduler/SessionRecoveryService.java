package com.ikonex.ibs_api.networkdevice.scheduler;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class SessionRecoveryService {

    private final HotspotSessionRepository sessionRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;

    public void recoverSessions(NetworkDevice device) {
        // Find active sessions for this device that haven't expired
        List<HotspotSession> activeSessions = sessionRepository
                .findByDeviceIdOrderByCreatedAtDesc(device.getId())
                .stream()
                .filter(s -> "ACTIVE".equals(s.getSessionStatus()))
                .filter(s -> s.getExpiresAt() != null && s.getExpiresAt().isAfter(LocalDateTime.now()))
                .toList();

        if (activeSessions.isEmpty()) {
            log.info("[Recovery] No active sessions to recover for device '{}'", device.getName());
            return;
        }

        log.info("[Recovery] Recovering {} session(s) for device '{}'",
                activeSessions.size(), device.getName());

        try {
            String password = aesEncryptionUtil.decrypt(device.getPassword());
            mikrotikClient.connect(device.getIpAddress(), device.getPort(),
                    device.getUsername(), password);

            // Get existing users already on MikroTik
            List<Map<String, String>> existingUsers =
                    mikrotikClient.executeCommand("/ip/hotspot/user/print");

            for (HotspotSession session : activeSessions) {
                String mac = session.getMacAddress(); // use MAC as the identifier

                boolean alreadyExists = existingUsers.stream()
                        .anyMatch(u -> mac.equals(u.get("name")));

                if (alreadyExists) {
                    log.info("[Recovery] User '{}' already on MikroTik — skipping", mac);
                    continue;
                }

                try {
                    mikrotikClient.executeCommand(
                            "/ip/hotspot/user/add",
                            "=name=" + mac,
                            "=password=" + mac,
                            "=mac-address=" + mac,
                            "=profile=" + (session.getBandwidthProfile() != null
                                    ? session.getBandwidthProfile() : "default")
                    );
                    log.info("[Recovery] Re-created hotspot user for MAC '{}'", mac);
                } catch (Exception e) {
                    log.error("[Recovery] Failed to recover MAC '{}': {}", mac, e.getMessage());
                }
            }

        } catch (Exception e) {
            log.error("[Recovery] Failed to connect to device '{}': {}",
                    device.getName(), e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }
}