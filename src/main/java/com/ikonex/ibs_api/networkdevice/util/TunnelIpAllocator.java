package com.ikonex.ibs_api.networkdevice.util;

import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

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
}