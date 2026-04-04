package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.dto.WgPeerResponse;
import org.springframework.stereotype.Service;

@Service
public class WireguardService {

    private static int lastIpOctet = 1; // starts at 10.8.0.2

    public WgPeerResponse createPeer(String deviceName) {
        try {
            // Generate keys
            String privateKey = run("wg genkey");
            String publicKey  = runWithInput("wg pubkey", privateKey);
            String vpnIp      = nextVpnIp();

            // Register peer on the server's wg0
            run(String.format(
                "wg set wg0 peer %s allowed-ips %s/32", publicKey, vpnIp
            ));

            WgPeerResponse peer = new WgPeerResponse();
            peer.setPrivateKey(privateKey);
            peer.setPublicKey(publicKey);
            peer.setVpnIp(vpnIp);
            return peer;

        } catch (Exception e) {
            throw new RuntimeException("WireGuard provisioning failed: " + e.getMessage());
        }
    }

    private synchronized String nextVpnIp() {
        lastIpOctet++;
        return "10.8.0." + lastIpOctet;
    }

    private String run(String command) throws Exception {
        Process p = Runtime.getRuntime().exec(command.split(" "));
        p.waitFor();
        return new String(p.getInputStream().readAllBytes()).trim();
    }

    private String runWithInput(String command, String input) throws Exception {
        Process p = Runtime.getRuntime().exec(command.split(" "));
        p.getOutputStream().write(input.getBytes());
        p.getOutputStream().close();
        p.waitFor();
        return new String(p.getInputStream().readAllBytes()).trim();
    }
}