package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.dto.WgPeerResponse;
import com.ikonex.ibs_api.networkdevice.dto.WireGuardCommandResponse;
import com.ikonex.ibs_api.networkdevice.dto.WireGuardRegisterRequest;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator;
import com.ikonex.ibs_api.networkdevice.repository.ProvisioningSessionRepository;
import com.ikonex.ibs_api.networkdevice.util.WireGuardInterface;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


@Service
public class WireGuardService {

    private static final Logger log = LoggerFactory.getLogger(WireGuardService.class);

    /** Device states whose peer was added by ibs-api and is put back at startup. */
    static final List<String> MANAGED_STATUSES = List.of("REGISTERED", "PROVISIONED", "CONNECTED");

    @Value("${wireguard.server.public-key:MOCK_SERVER_PUBLIC_KEY}")
    private String serverPublicKey;

    private final TunnelIpAllocator tunnelIpAllocator;
    private final NetworkDeviceRepository deviceRepository;
    private final ProvisioningSessionRepository sessionRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final WireGuardInterface wireGuardInterface;
    private final TenantRunner tenantRunner;

    public WireGuardService(TunnelIpAllocator tunnelIpAllocator,
                            NetworkDeviceRepository deviceRepository,
                            ProvisioningSessionRepository sessionRepository,
                            AesEncryptionUtil aesEncryptionUtil,
                            WireGuardInterface wireGuardInterface,
                            TenantRunner tenantRunner) {
        this.tunnelIpAllocator = tunnelIpAllocator;
        this.deviceRepository = deviceRepository;
        this.sessionRepository = sessionRepository;
        this.aesEncryptionUtil = aesEncryptionUtil;
        this.wireGuardInterface = wireGuardInterface;
        this.tenantRunner = tenantRunner;
    }

    /**
     * Puts back the peers ibs-api added, after a server or interface restart. The
     * configuration file is never written, so the database is where these peers are kept.
     * A peer that is refused (its key or address is already on the interface) is logged
     * and skipped; nothing that is already there is changed.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void restoreManagedPeers() {
        if (wireGuardInterface.isMock()) {
            return;
        }
        List<NetworkDevice> devices;
        try {
            devices = tenantRunner.callAsPlatform("job:wireguard-restore", deviceRepository::findByActiveTrue);
        } catch (RuntimeException ex) {
            log.error("[WireGuard] Could not read the managed peers: {}", ex.getMessage());
            return;
        }
        int restored = 0;
        for (NetworkDevice device : devices) {
            String key = device.getWireguardPublicKey();
            String ip = device.getVpnIp();
            if (key == null || key.isBlank() || ip == null || ip.isBlank()
                    || device.getWireguardStatus() == null || !MANAGED_STATUSES.contains(device.getWireguardStatus())) {
                continue;
            }
            try {
                wireGuardInterface.addPeer(key, ip.replaceAll("/.*$", ""));
                restored++;
            } catch (RuntimeException ex) {
                log.warn("[WireGuard] Peer of {} not restored: {}", device.getName(), ex.getMessage());
            }
        }
        log.info("[WireGuard] {} managed peer(s) present on {}", restored, wireGuardInterface.name());
    }
  
    public boolean peerExists(String publicKey) {
        return deviceRepository.existsByWireguardPublicKey(publicKey);
    }

    
    public WireGuardCommandResponse registerPeer(WireGuardRegisterRequest request) {

        String publicKey = request.getPublicKey();
        String deviceName = request.getDeviceName();
        String vpnDnsName = request.getVpnDnsName();
        int vpnPort = request.getVpnPort() != null ? request.getVpnPort() : 51224;

       
        String tunnelIp = tunnelIpAllocator.allocate("wireguard:" + deviceName);

        log.info("[WireGuard] Registering: {} → tunnelIp: {} via {}:{}",
                deviceName, tunnelIp, vpnDnsName, vpnPort);

        wireGuardInterface.addPeer(publicKey, tunnelIp);
        saveDevice(request, publicKey, tunnelIp);    
        return buildCommandResponse(publicKey, tunnelIp, vpnDnsName, vpnPort);
    }
   
    /**
     * Fails when the API cannot operate the server's WireGuard interface. Checked before a
     * provisioning command is issued, so the fault shows in the dashboard and not on a router.
     */
    public void requireInterfaceReady() {
        if (wireGuardInterface.isMock()) {
            return;
        }
        wireGuardInterface.peers();
        // a router given any other key can never connect; the configured value is not logged,
        // because the usual mistake is to put the server's private key there
        String actual = wireGuardInterface.publicKey();
        if (actual != null && !actual.equals(serverPublicKey == null ? null : serverPublicKey.trim())) {
            throw new IllegalStateException("WIREGUARD_SERVER_PUBLIC_KEY is not the public key of "
                    + wireGuardInterface.name() + " (expected " + actual + ")");
        }
    }

    public void registerMikrotikPeer(String publicKey, String tunnelIp) {
        wireGuardInterface.addPeer(publicKey, tunnelIp);
    }

    /** Registers a router-initiated ZTP peer. The router dials in, so the server sets no endpoint. */
    public void registerZtpPeer(String publicKey, String tunnelIp) {
        wireGuardInterface.addPeer(publicKey, tunnelIp);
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
        String tunnelIp = tunnelIpAllocator.allocate("wireguard:" + deviceName);
        log.info("[WireGuard] Auto-creating peer for: {} → tunnelIp: {}", deviceName, tunnelIp);

        WgPeerResponse response = new WgPeerResponse();
        response.setPublicKey(serverPublicKey);
        response.setVpnIp(tunnelIp);
        return response;
    }

    /**
     * Removes a peer that ibs-api has a record of (a device or a provisioning session).
     * A key with no record is a peer someone added on the server: it is refused here.
     */
    public void removePeer(String publicKey) {
        if (publicKey == null || !(deviceRepository.existsByWireguardPublicKey(publicKey)
                || sessionRepository.existsByWireguardPublicKey(publicKey))) {
            throw new IllegalArgumentException("Unknown WireGuard peer: not removed");
        }
        wireGuardInterface.removePeer(publicKey);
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
