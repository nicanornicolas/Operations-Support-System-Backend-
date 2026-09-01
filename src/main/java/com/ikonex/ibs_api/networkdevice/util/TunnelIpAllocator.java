package com.ikonex.ibs_api.networkdevice.util;

import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

@Component
public class TunnelIpAllocator {

    @Value("${wireguard.tunnel.base-ip:10.20.20}")
    private String baseIp;

    private final NetworkDeviceRepository deviceRepository;

    public TunnelIpAllocator(NetworkDeviceRepository deviceRepository) {
        this.deviceRepository = deviceRepository;
    }

    /**
     * Finds the last assigned tunnel IP in the DB and increments it.
     * First device gets .2 (server is always .1)
     */
    public String assignNextTunnelIp() {
        return deviceRepository.findTopByVpnIpNotNullOrderByVpnIpDesc()
                .map(device -> {
                    String lastIp = device.getVpnIp();
                    String[] parts = lastIp.split("\\.");
                    int last = Integer.parseInt(parts[3]) + 1;
                    if (last > 254) {
                        throw new RuntimeException("Tunnel IP pool exhausted. Max 253 devices per subnet.");
                    }
                    return baseIp + "." + last;
                })
                .orElse(baseIp + ".2"); // very first device
    }

    /** Allocates from the configured CIDR without changing legacy allocation behavior. */
    public String assignNextZtpTunnelIp() {
        String[] cidr = baseIp.split("/");
        if (cidr.length != 2 || !"16".equals(cidr[1])) {
            throw new IllegalStateException("ZTP requires wireguard.tunnel.base-ip to be an IPv4 /16 CIDR");
        }
        String[] octets = cidr[0].split("\\.");
        if (octets.length != 4) throw new IllegalStateException("Invalid WireGuard tunnel CIDR");
        int first = Integer.parseInt(octets[0]);
        int second = Integer.parseInt(octets[1]);
        Set<String> assigned = new HashSet<>();
        deviceRepository.findAll().forEach(d -> { if (d.getVpnIp() != null) assigned.add(d.getVpnIp().replaceAll("/.*$", "")); });
        for (int host = 2; host < 65535; host++) {
            String candidate = first + "." + second + "." + (host / 256) + "." + (host % 256);
            if (!assigned.contains(candidate)) return candidate;
        }
        throw new IllegalStateException("WireGuard ZTP tunnel pool is exhausted");
    }
}
