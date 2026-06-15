package com.ikonex.ibs_api.customer.hotspot.integration;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class HotspotMikrotikIntegration {

    private final MikrotikClient mikrotikClient;
    private final AesEncryptionUtil aesEncryptionUtil;

    public void ensureHotspotUser(NetworkDevice device, String username, String password,
                                  String profile, Integer sharedUsers, String comment) {
        try {
            connect(device);
            ensureProfile(profile, sharedUsers);

            if (!userExists(username)) {
                mikrotikClient.executeCommand(
                        "/ip/hotspot/user/add",
                        "=name=" + username,
                        "=password=" + password,
                        "=profile=" + profile,
                        "=comment=" + comment
                );
                log.info("[Hotspot-MikroTik] User {} created on {}", username, device.getName());
            } else {
                log.info("[Hotspot-MikroTik] User {} already exists on {}", username, device.getName());
            }
        } finally {
            mikrotikClient.disconnect();
        }
    }

    public void loginUser(NetworkDevice device, String username, String password, String ip, String mac) {
        try {
            connect(device);
            List<String> params = new ArrayList<>();
            params.add("=user=" + username);
            params.add("=password=" + password);
            if (ip != null && !ip.isBlank()) {
                params.add("=ip=" + ip);
            }
            if (mac != null && !mac.isBlank() && !"00:00:00:00:00:00".equalsIgnoreCase(mac)) {
                params.add("=mac-address=" + mac);
            }
            mikrotikClient.executeCommand("/ip/hotspot/active/login", params.toArray(new String[0]));
            log.info("[Hotspot-MikroTik] Auto-logged in user: {} on {}", username, device.getName());
        } catch (Exception e) {
            log.warn("[Hotspot-MikroTik] Auto-login failed for user {}: {}", username, e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    public List<Map<String, String>> getActiveSessions(NetworkDevice device) {
        try {
            connect(device);
            return mikrotikClient.executeCommand("/ip/hotspot/active/print");
        } finally {
            mikrotikClient.disconnect();
        }
    }

    public void disconnectActiveSession(NetworkDevice device, String username, String macAddress) {
        try {
            connect(device);
            List<Map<String, String>> active = mikrotikClient.executeCommand(
                    "/ip/hotspot/active/print",
                    "?user=" + username
            );

            for (Map<String, String> session : active) {
                if (macAddress != null && !macAddress.isBlank()) {
                    String sessionMac = session.get("mac-address");
                    if (sessionMac == null || !sessionMac.equalsIgnoreCase(macAddress)) {
                        continue;
                    }
                }
                String id = session.get(".id");
                if (id != null) {
                    mikrotikClient.executeCommand("/ip/hotspot/active/remove", "=.id=" + id);
                }
            }
            log.info("[Hotspot-MikroTik] Disconnected active session for {} on {}", username, device.getName());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    public void disconnectUser(NetworkDevice device, String username) {
        try {
            connect(device);
            List<Map<String, String>> active = mikrotikClient.executeCommand(
                    "/ip/hotspot/active/print",
                    "?user=" + username
            );

            for (Map<String, String> session : active) {
                String id = session.get(".id");
                if (id != null) {
                    mikrotikClient.executeCommand("/ip/hotspot/active/remove", "=.id=" + id);
                }
            }
            log.info("[Hotspot-MikroTik] All active sessions removed for {} on {}", username, device.getName());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    private boolean userExists(String username) {
        List<Map<String, String>> users = mikrotikClient.executeCommand(
                "/ip/hotspot/user/print",
                "?name=" + username
        );
        return !users.isEmpty();
    }

    private void ensureProfile(String profileName, Integer sharedUsers) {
        if (profileName == null || profileName.isBlank() || "default".equals(profileName)) {
            return;
        }

        int shared = sharedUsers != null ? sharedUsers : 1;
        List<Map<String, String>> profiles = mikrotikClient.executeCommand(
                "/ip/hotspot/user/profile/print",
                "?name=" + profileName
        );

        if (profiles.isEmpty()) {
            mikrotikClient.executeCommand(
                    "/ip/hotspot/user/profile/add",
                    "=name=" + profileName,
                    "=shared-users=" + shared,
                    "=rate-limit=" + profileName
            );
            log.info("[Hotspot-MikroTik] Created profile {} with shared-users={}", profileName, shared);
        } else {
            String id = profiles.get(0).get(".id");
            mikrotikClient.executeCommand(
                    "/ip/hotspot/user/profile/set",
                    "=.id=" + id,
                    "=shared-users=" + shared,
                    "=rate-limit=" + profileName
            );
        }
    }

    public void provisionHotspotGateway(NetworkDevice device, String portalUrl, String apiServerIp) {
        try {
            connect(device);
            log.info("[Hotspot-MikroTik] Provisioning gateway: {} portal={} api={}",
                    device.getName(), portalUrl, apiServerIp);

            String portalHost = extractHost(portalUrl);
            ensureWalledGarden(portalHost, "IBS-Portal-UI");
            if (apiServerIp != null && !apiServerIp.isBlank()) {
                ensureWalledGarden(apiServerIp, "IBS-API-Server");
            }

            List<Map<String, String>> hotspots = mikrotikClient.executeCommand("/ip/hotspot/print");
            for (Map<String, String> hs : hotspots) {
                String id = hs.get(".id");
                if (id != null) {
                    mikrotikClient.executeCommand("/ip/hotspot/enable", "=.id=" + id);
                }
            }

            log.info("[Hotspot-MikroTik] Provisioning completed for {}", device.getName());
        } catch (Exception e) {
            log.error("[Hotspot-MikroTik] Provisioning failed for {}: {}", device.getName(), e.getMessage());
            throw new RuntimeException("MikroTik Provisioning failed: " + e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    private void ensureWalledGarden(String dstAddress, String comment) {
        List<Map<String, String>> entries = mikrotikClient.executeCommand(
                "/ip/hotspot/walled-garden/ip/print",
                "?dst-address=" + dstAddress
        );
        if (entries.isEmpty()) {
            mikrotikClient.executeCommand(
                    "/ip/hotspot/walled-garden/ip/add",
                    "=dst-address=" + dstAddress,
                    "=action=accept",
                    "=comment=" + comment
            );
        }
    }

    private String extractHost(String url) {
        if (url == null || !url.contains("://")) {
            return url != null ? url : "184.168.21.114";
        }
        return url.split("://")[1].split(":")[0].split("/")[0];
    }

    private void connect(NetworkDevice device) {
        String password = aesEncryptionUtil.decrypt(device.getPassword());
        mikrotikClient.connect(device.getIpAddress(), device.getPort(), device.getUsername(), password);
    }
}
