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
   
    public WgPeerResponse createPeer(String deviceName) {
        String tunnelIp = tunnelIpAllocator.assignNextTunnelIp();
        log.info("[WireGuard] Auto-creating peer for: {} → tunnelIp: {}", deviceName, tunnelIp);

        WgPeerResponse response = new WgPeerResponse();
        response.setPublicKey(serverPublicKey);
        response.setVpnIp(tunnelIp);
        return response;
    }

    public void removePeer(String publicKey) {
        if (mockMode) {
            log.info("[WireGuard][MOCK] Would remove peer {}", publicKey);
            return;
        }
        try {           
            new ProcessBuilder("wg", "set", "wg-billing", "peer", publicKey, "remove")
                    .redirectErrorStream(true).start().waitFor();
           
            removeFromConfig(wgBillingConfigPath, publicKey);

            log.info("[WireGuard] Removed peer: {}", publicKey);
        } catch (IOException | InterruptedException e) {
            log.error("[WireGuard] Failed to remove peer {}: {}", publicKey, e.getMessage());
        }
    }
  
    private void addPeerToWgBilling(String publicKey, String tunnelIp,
                                     String vpnDnsName, int vpnPort) {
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
        Path path = Path.of(configPath);
        String content = Files.readString(path);
        String cleaned = content.replaceAll(
            "(?s)#[^\n]*\n\\[Peer\\]\nPublicKey = " +
            java.util.regex.Pattern.quote(publicKey) + ".*?(?=\n#|\n\\[|$)",
            ""
        ).trim();
        Files.writeString(path, cleaned);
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