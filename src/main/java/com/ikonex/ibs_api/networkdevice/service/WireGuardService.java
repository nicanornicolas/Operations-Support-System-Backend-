package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.dto.WgPeerResponse;
import com.ikonex.ibs_api.networkdevice.dto.WireGuardCommandResponse;
import com.ikonex.ibs_api.networkdevice.dto.WireGuardRegisterRequest;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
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
import java.util.Map;


@Service
public class WireGuardService {

    private static final Logger log = LoggerFactory.getLogger(WireGuardService.class);

    private static final String PUBKEY_REGEX = "^[A-Za-z0-9+/=]{44}$";
    private static final String IP_REGEX = "^10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$";
    private static final String HOSTNAME_REGEX = "^[A-Za-z0-9.-]+$";

    @Value("${wireguard.mock:true}")
    private boolean mockMode;

    @Value("${wireguard.config.path:/etc/wireguard/wg0.conf}")
    private String wg0ConfigPath;

    @Value("${wireguard.billing.config.path:/etc/wireguard/wg-billing.conf}")
    private String wgBillingConfigPath;

    @Value("${wireguard.server.public-key:MOCK_SERVER_PUBLIC_KEY}")
    private String serverPublicKey;

    @Value("${wireguard.server.endpoint:184.168.21.114:51820}")
    private String serverEndpoint;

    @Value("${wireguard.tunnel.base-ip:192.168.216}")
    private String baseTunnelIp;

    @Value("${wireguard.tunnel.start-index:4}")
    private int tunnelStartIndex;

    private final TunnelIpAllocator tunnelIpAllocator;
    private final NetworkDeviceRepository deviceRepository;
    private final AesEncryptionUtil aesEncryptionUtil;

    public WireGuardService(TunnelIpAllocator tunnelIpAllocator,
                            NetworkDeviceRepository deviceRepository,
                            AesEncryptionUtil aesEncryptionUtil) {
        this.tunnelIpAllocator = tunnelIpAllocator;
        this.deviceRepository = deviceRepository;
        this.aesEncryptionUtil = aesEncryptionUtil;
    }
  
    public boolean peerExists(String publicKey) {
        return deviceRepository.existsByWireguardPublicKey(publicKey);
    }

    
    public WireGuardCommandResponse registerPeer(WireGuardRegisterRequest request) {

        String publicKey = request.getPublicKey();
        String deviceName = request.getDeviceName();
        String vpnDnsName = request.getVpnDnsName();
        int vpnPort = request.getVpnPort() != null ? request.getVpnPort() : 51224;

       
        String tunnelIp = tunnelIpAllocator.assignNextTunnelIp();

        log.info("[WireGuard] Registering: {} → tunnelIp: {} via {}:{}",
                deviceName, tunnelIp, vpnDnsName, vpnPort);

        if (mockMode) {
            log.info("[WireGuard][MOCK] Would add peer {} to wg-billing", publicKey);
        } else {            
            addPeerToWgBilling(publicKey, tunnelIp, vpnDnsName, vpnPort);
        }     
        saveDevice(request, publicKey, tunnelIp);    
        return buildCommandResponse(publicKey, tunnelIp, vpnDnsName, vpnPort);
    }
   
    public void registerMikrotikPeer(String publicKey, String tunnelIp) {
        if (mockMode) {
            log.info("[WireGuard][MOCK] Would register MikroTik peer {} → {}", publicKey, tunnelIp);
            return;
        }
        addPeerToWgBilling(publicKey, tunnelIp, "wireguard-server", 51820);
        log.info("[WireGuard] Registered MikroTik peer {} → {}", publicKey, tunnelIp);
    }

    /** Registers a router-initiated ZTP peer. The server must not set a fake endpoint. */
    public void registerZtpPeer(String publicKey, String tunnelIp) {
        if (mockMode) {
            log.info("[WireGuard][MOCK] Would register ZTP peer {} → {}", publicKey, tunnelIp);
            return;
        }
        validatePublicKey(publicKey);
        validateTunnelIp(tunnelIp);
        try {
            int exit = new ProcessBuilder("wg", "set", "wg-billing", "peer", publicKey,
                    "allowed-ips", tunnelIp + "/32", "persistent-keepalive", "15")
                    .redirectErrorStream(true).start().waitFor();
            if (exit != 0) throw new IllegalStateException("wg set wg-billing failed with exit code " + exit);
            String peerBlock = String.format("%n# ZTP peer%n[Peer]%nPublicKey = %s%nAllowedIPs = %s/32%nPersistentKeepalive = 15%n", publicKey, tunnelIp);
            Files.writeString(Path.of(wgBillingConfigPath), peerBlock, StandardOpenOption.APPEND);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Failed to register ZTP WireGuard peer", e);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to register ZTP WireGuard peer", e);
        }
    }

    public String generateZtpScript(String routerName, String clientPublicKey, String vpnIp) {
        return String.format("""
            # ================ ZTP Script for %s ================
            # Generated by IBS-API — Paste ALL lines into MikroTik terminal

            # Step 1: Create WireGuard interface
            /interface/wireguard/add name=wg-ibs listen-port=51820

            # Step 2: Add server as peer
            /interface/wireguard/peers/add \\
                interface=wg-ibs \\
                public-key="%s" \\
                endpoint-address=%s \\
                endpoint-port=51820 \\
                allowed-address=10.8.0.0/24 \\
                persistent-keepalive=25s

            # Step 3: Assign tunnel IP
            /ip/address/add address=%s/24 interface=wg-ibs

            # Step 4: Add route to billing/management network
            /ip/route/add dst-address=10.8.0.0/16 gateway=wg-ibs

            ==========================================================""",
                routerName, serverPublicKey, vpnIp, vpnIp);
    }

    public WgPeerResponse createPeer(String deviceName) {
        String tunnelIp = tunnelIpAllocator.assignNextTunnelIp();
        log.info("[WireGuard] Auto-creating peer for: {} → tunnelIp: {}", deviceName, tunnelIp);

        WgPeerResponse response = new WgPeerResponse();
        response.setPublicKey(serverPublicKey);
        response.setVpnIp(tunnelIp);
        return response;
    }

    public void removePeer(String publicKey) {
        if (!mockMode) {
            validatePublicKey(publicKey);
        }
        if (mockMode) {
            log.info("[WireGuard][MOCK] Would remove peer {}", publicKey);
            return;
        }
        try {           
            int exit = new ProcessBuilder("wg", "set", "wg-billing", "peer", publicKey, "remove")
                    .redirectErrorStream(true).start().waitFor();
            if (exit != 0) {
                throw new IllegalStateException("wg set wg-billing peer remove failed with exit code " + exit);
            }
            
            removeFromConfig(wgBillingConfigPath, publicKey);

            log.info("[WireGuard] Removed peer: {}", publicKey);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("[WireGuard] Failed to remove peer {}: {}", publicKey, e.getMessage());
            throw new IllegalStateException("Failed to remove WireGuard peer: " + publicKey, e);
        } catch (IOException e) {
            log.error("[WireGuard] Failed to remove peer {}: {}", publicKey, e.getMessage());
            throw new IllegalStateException("Failed to remove WireGuard peer: " + publicKey, e);
        }
    }
  
    private void addPeerToWgBilling(String publicKey, String tunnelIp,
                                     String vpnDnsName, int vpnPort) {
        if (!mockMode) {
            validatePublicKey(publicKey);
            validateTunnelIp(tunnelIp);
            validateVpnHost(vpnDnsName);
            validatePort(vpnPort);
        }
        try {          
            int exit = new ProcessBuilder(
                    "wg", "set", "wg-billing",
                    "peer", publicKey,
                    "allowed-ips", tunnelIp + "/32",
                    "endpoint", vpnDnsName + ":" + vpnPort,
                    "persistent-keepalive", "15"
            ).redirectErrorStream(true).start().waitFor();

            if (exit != 0) {
                log.warn("[WireGuard] wg set wg-billing exited with code: {}", exit);
            }
    
            String peerBlock = String.format(
                "%n# %s — added %s%n[Peer]%nPublicKey = %s%n" +
                "AllowedIPs = %s/32%nEndpoint = %s:%d%nPersistentKeepalive = 15%n",
                vpnDnsName, LocalDateTime.now(), publicKey, tunnelIp, vpnDnsName, vpnPort
            );
            Files.writeString(Path.of(wgBillingConfigPath), peerBlock, StandardOpenOption.APPEND);

            log.info("[WireGuard] Added peer {} to wg-billing → {}", publicKey, tunnelIp);

        } catch (IOException | InterruptedException e) {
            throw new RuntimeException("Failed to add peer to wg-billing: " + e.getMessage(), e);
        }
    }

    private void saveDevice(WireGuardRegisterRequest request,
                             String publicKey, String tunnelIp) {

        if (deviceRepository.existsByWireguardPublicKey(publicKey)) {
            log.info("[WireGuard] Peer already in DB, skipping save");
            return;
        }

        NetworkDevice device = new NetworkDevice();
        device.setName(request.getDeviceName());
        device.setIpAddress(tunnelIp);         
        device.setVpnIp(tunnelIp);
        device.setPort(8728);                   
        device.setDeviceType("MIKROTIK");
        device.setWireguardPublicKey(publicKey);
        device.setWireguardStatus("REGISTERED");

        device.setUsername(request.getUsername() != null ? request.getUsername() : "pending");
        device.setPassword(request.getPassword() != null
                ? aesEncryptionUtil.encrypt(request.getPassword()) : "pending");
   
        device.setSite(request.getSite());
        device.setRegion(request.getRegion());
        device.setLocation(request.getLocation());
        device.setMaxSessions(request.getMaxSessions());
        device.setDescription(request.getDescription());

        device.setActive(true);
        device.setOnline(false);

        deviceRepository.save(device);
        log.info("[WireGuard] Device saved: {} → {}", request.getDeviceName(), tunnelIp);
    }
 
    private void removeFromConfig(String configPath, String publicKey) throws IOException {
        validatePublicKey(publicKey);
        Path path = Path.of(configPath);
        String content = Files.readString(path);
        String cleaned = content.replaceAll(
            "(?s)#[^\n]*\n\\[Peer\\]\nPublicKey = " +
            java.util.regex.Pattern.quote(publicKey) + ".*?(?=\n#|\n\\[|$)",
            ""
        ).trim();
        Files.writeString(path, cleaned);
    }

    private void validatePublicKey(String publicKey) {
        if (publicKey == null || !publicKey.matches(PUBKEY_REGEX)) {
            throw new IllegalArgumentException("Invalid WireGuard public key format");
        }
    }

    private void validateTunnelIp(String tunnelIp) {
        if (tunnelIp == null || !tunnelIp.matches(IP_REGEX)) {
            throw new IllegalArgumentException("Invalid tunnel IP format");
        }
    }

    private void validateVpnHost(String host) {
        if (host == null || !host.matches(HOSTNAME_REGEX)) {
            throw new IllegalArgumentException("Invalid VPN host format");
        }
    }

    private void validatePort(int port) {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Invalid port number");
        }
    }


    private WireGuardCommandResponse buildCommandResponse(String clientPublicKey,
                                                           String tunnelIp,
                                                           String vpnDnsName,
                                                           int vpnPort) {
        
        Map<String, String> commands = new LinkedHashMap<>();

        commands.put("step1_addServerPeer", String.format(
            "/interface/wireguard/peers/add " +
            "interface=back-to-home-vpn " +
            "public-key=\"%s\" " +
            "allowed-address=192.168.216.3/32 " +
            "persistent-keepalive=15",
            serverPublicKey));

        commands.put("step2_verify",
            "/interface/wireguard/peers/print");
   
        Map<String, Object> nextBody = new LinkedHashMap<>();
        nextBody.put("tunnelIp", tunnelIp);
        nextBody.put("message", "Device registered. " +
            "If credentials were not provided, update via PATCH /api/v1/network-devices/{id}");

        WireGuardCommandResponse.NextStep next = new WireGuardCommandResponse.NextStep();
        next.setMessage("Device fully registered. Paste step1 command on MikroTik terminal.");
        next.setEndpoint("GET /api/v1/network-devices");
        next.setBody(nextBody);

        WireGuardCommandResponse response = new WireGuardCommandResponse();
        response.setStatus("REGISTERED");
        response.setMessage("Device registered successfully. Paste the command below on MikroTik terminal.");
        response.setTunnelIp(tunnelIp);
        response.setServerPublicKey(serverPublicKey);
        response.setCommands(commands);
        response.setNext(next);

        return response;
    }
}
