package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.dto.WgPeerResponse;
import com.ikonex.ibs_api.networkdevice.dto.WireGuardCommandResponse;
import com.ikonex.ibs_api.networkdevice.dto.WireGuardRegisterRequest;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// ═══════════════════════════════════════════════════════════════════════════
// WIREGUARD SERVICE
// Handles peer registration for both dev (Windows mock) and prod (Linux real)
// OS-aware: uses sudo on Linux, skips it on Windows
// ═══════════════════════════════════════════════════════════════════════════
@Service
public class WireGuardService {

    private static final Logger log = LoggerFactory.getLogger(WireGuardService.class);

    // true on Windows dev, false on Linux prod
    private static final boolean IS_WINDOWS =
            System.getProperty("os.name").toLowerCase().contains("win");

    @Value("${wireguard.mock:true}")
    private boolean mockMode;

    @Value("${wireguard.config.path:/etc/wireguard/wg0.conf}")
    private String configPath;

    @Value("${wireguard.server.public-key:MOCK_SERVER_PUBLIC_KEY}")
    private String serverPublicKey;

    @Value("${wireguard.server.endpoint:184.168.21.114:51820}")
    private String serverEndpoint;

    @Value("${wireguard.tunnel.base-ip:10.8.0}")
    private String baseTunnelIp;

    private final TunnelIpAllocator tunnelIpAllocator;
    private final NetworkDeviceRepository deviceRepository;

    public WireGuardService(TunnelIpAllocator tunnelIpAllocator,
                            NetworkDeviceRepository deviceRepository) {
        this.tunnelIpAllocator = tunnelIpAllocator;
        this.deviceRepository = deviceRepository;
    }

    // ── Build wg command — adds sudo on Linux, not on Windows ────────────
    private List<String> wgCommand(String... args) {
        List<String> cmd = new java.util.ArrayList<>();
        if (!IS_WINDOWS) {
            cmd.add("sudo"); // Linux needs sudo
        }
        cmd.add("wg");
        for (String arg : args) {
            cmd.add(arg);
        }
        return cmd;
    }

    // ── Called by WireGuardController (manual key exchange flow) ──────────
    public boolean peerExists(String publicKey) {
        return deviceRepository.existsByWireguardPublicKey(publicKey);
    }

    public WireGuardCommandResponse registerPeer(WireGuardRegisterRequest request) {
        String publicKey = request.getPublicKey();
        String deviceName = request.getDeviceName();
        String tunnelIp = tunnelIpAllocator.assignNextTunnelIp();

        log.info("[WireGuard] OS: {} | mockMode: {} | Registering peer: {} → tunnelIp: {}",
                IS_WINDOWS ? "Windows" : "Linux", mockMode, deviceName, tunnelIp);

        if (mockMode) {
            log.info("[WireGuard][MOCK] Would append peer {} with tunnelIp {}", publicKey, tunnelIp);
        } else {
            appendPeerToConfig(publicKey, tunnelIp, deviceName);
            hotReloadWireGuard(publicKey, tunnelIp);
        }

        savePendingPeer(publicKey, deviceName, tunnelIp);
        return buildCommandResponse(publicKey, tunnelIp);
    }

    // ── Called by NetworkDeviceService (automatic LAN flow) ───────────────
    public WgPeerResponse createPeer(String deviceName) {
        String tunnelIp = tunnelIpAllocator.assignNextTunnelIp();

        log.info("[WireGuard] Auto-creating peer for: {} → tunnelIp: {}", deviceName, tunnelIp);

        if (mockMode) {
            log.info("[WireGuard][MOCK] Would create peer for {} with tunnelIp {}", deviceName, tunnelIp);
        } else {
            appendPeerToConfig("PENDING_" + deviceName.replaceAll("\\s+", "_"), tunnelIp, deviceName);
        }

        WgPeerResponse response = new WgPeerResponse();
        response.setPublicKey(serverPublicKey);
        response.setVpnIp(tunnelIp);
        return response;
    }

    // ── Remove peer ───────────────────────────────────────────────────────
    public void removePeer(String publicKey) {
        if (mockMode) {
            log.info("[WireGuard][MOCK] Would remove peer {}", publicKey);
            return;
        }
        try {
            new ProcessBuilder(wgCommand("set", "wg0", "peer", publicKey, "remove"))
                    .redirectErrorStream(true).start().waitFor();
            removeFromConfig(publicKey);
            log.info("[WireGuard] Removed peer: {}", publicKey);
        } catch (IOException | InterruptedException e) {
            log.error("[WireGuard] Failed to remove peer {}: {}", publicKey, e.getMessage());
        }
    }

    // ── Private: write peer block to wg0.conf ─────────────────────────────
    private void appendPeerToConfig(String publicKey, String tunnelIp, String deviceName) {
        try {
            String peerBlock = String.format(
                    "%n# %s — added %s%n[Peer]%nPublicKey = %s%nAllowedIPs = %s/32%nPersistentKeepalive = 25%n",
                    deviceName, LocalDateTime.now(), publicKey, tunnelIp
            );
            Files.writeString(Path.of(configPath), peerBlock, StandardOpenOption.APPEND);
            log.info("[WireGuard] Appended peer {} to {}", publicKey, configPath);

            // Sync config to live WireGuard without dropping existing tunnels
            syncConfig();

        } catch (IOException e) {
            throw new RuntimeException("Failed to write peer to wg0.conf: " + e.getMessage(), e);
        }
    }

    // ── Private: hot reload single peer without dropping existing tunnels ──
    private void hotReloadWireGuard(String publicKey, String tunnelIp) {
        try {
            int exit = new ProcessBuilder(
                    wgCommand("set", "wg0",
                            "peer", publicKey,
                            "allowed-ips", tunnelIp + "/32",
                            "persistent-keepalive", "25")
            ).redirectErrorStream(true).start().waitFor();

            if (exit != 0) {
                throw new RuntimeException("wg set command failed with exit code: " + exit);
            }
            log.info("[WireGuard] Hot reloaded peer {} → {}", publicKey, tunnelIp);
        } catch (IOException | InterruptedException e) {
            throw new RuntimeException("Failed to reload WireGuard: " + e.getMessage(), e);
        }
    }

    // ── Private: sync wg0.conf to live WireGuard ──────────────────────────
    private void syncConfig() {
        try {
            List<String> cmd = new java.util.ArrayList<>();
            if (!IS_WINDOWS) cmd.add("sudo");
            cmd.add("wg");
            cmd.add("syncconf");
            cmd.add("wg0");
            cmd.add(configPath);

            int exit = new ProcessBuilder(cmd)
                    .redirectErrorStream(true).start().waitFor();

            if (exit != 0) {
                log.warn("[WireGuard] syncconf exited with code: {}", exit);
            } else {
                log.info("[WireGuard] syncconf completed successfully");
            }
        } catch (IOException | InterruptedException e) {
            log.warn("[WireGuard] syncconf failed: {}", e.getMessage());
        }
    }

    // ── Private: remove peer block from wg0.conf ──────────────────────────
    private void removeFromConfig(String publicKey) throws IOException {
        Path path = Path.of(configPath);
        String content = Files.readString(path);
        String cleaned = content.replaceAll(
                "(?s)#[^\n]*\n\\[Peer\\]\nPublicKey = " +
                java.util.regex.Pattern.quote(publicKey) + ".*?(?=\n#|\n\\[|$)",
                ""
        ).trim();
        Files.writeString(path, cleaned);
    }

    // ── Private: save placeholder to reserve tunnel IP in DB ──────────────
    private void savePendingPeer(String publicKey, String deviceName, String tunnelIp) {
        if (!deviceRepository.existsByWireguardPublicKey(publicKey)) {
            NetworkDevice placeholder = new NetworkDevice();
            placeholder.setName(deviceName);
            placeholder.setWireguardPublicKey(publicKey);
            placeholder.setVpnIp(tunnelIp);
            placeholder.setIpAddress(tunnelIp);
            placeholder.setPort(8728);
            placeholder.setDeviceType("MIKROTIK");
            placeholder.setWireguardStatus("PENDING");
            placeholder.setUsername("pending");
            placeholder.setPassword("pending");
            placeholder.setActive(false);
            placeholder.setOnline(false);
            deviceRepository.save(placeholder);
        }
    }

    // ── Private: build response with copy-paste MikroTik commands ─────────
    private WireGuardCommandResponse buildCommandResponse(String clientPublicKey, String tunnelIp) {
        String[] parts = serverEndpoint.split(":");
        String serverIp = parts[0];
        String serverPort = parts.length > 1 ? parts[1] : "51820";

        Map<String, String> commands = new LinkedHashMap<>();
        commands.put("step1_createInterface",
                "/interface/wireguard/add name=wg-billing listen-port=51820");
        commands.put("step2_addPeer", String.format(
                "/interface/wireguard/peers/add interface=wg-billing " +
                "public-key=\"%s\" endpoint-address=\"%s\" endpoint-port=%s " +
                "allowed-address=\"0.0.0.0/0\" persistent-keepalive=25",
                serverPublicKey, serverIp, serverPort));
        commands.put("step3_assignIp", String.format(
                "/ip/address/add address=\"%s/24\" interface=wg-billing", tunnelIp));
        commands.put("step4_firewallRule",
                "/ip/firewall/filter/add chain=input protocol=udp dst-port=51820 " +
                "action=accept place-before=0 comment=\"Allow wg-billing\"");
        commands.put("step5_verify",
                "/interface/wireguard/peers/print");

        Map<String, Object> nextBody = new LinkedHashMap<>();
        nextBody.put("ipAddress", tunnelIp);
        nextBody.put("deviceType", "MIKROTIK");
        nextBody.put("port", 8728);
        nextBody.put("wireguardPublicKey", clientPublicKey);

        WireGuardCommandResponse.NextStep next = new WireGuardCommandResponse.NextStep();
        next.setMessage("Once tunnel is UP, complete device registration using:");
        next.setEndpoint("POST /api/v1/network-devices");
        next.setBody(nextBody);

        WireGuardCommandResponse response = new WireGuardCommandResponse();
        response.setStatus("PEER_REGISTERED");
        response.setMessage("Peer registered. Paste commands into MikroTik terminal IN ORDER.");
        response.setTunnelIp(tunnelIp);
        response.setServerPublicKey(serverPublicKey);
        response.setCommands(commands);
        response.setNext(next);

        return response;
    }
}