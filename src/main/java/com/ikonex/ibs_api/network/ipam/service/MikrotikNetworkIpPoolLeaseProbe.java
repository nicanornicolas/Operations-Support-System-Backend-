package com.ikonex.ibs_api.network.ipam.service;

import com.ikonex.ibs_api.network.ipam.entity.NetworkIpPoolRow;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reads /ip/dhcp-server/lease on the pool's router. A lease counts as in use only
 * when it is bound and not disabled: waiting, offered, expired and disabled leases,
 * and static bindings that are not currently bound, do not occupy an address.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MikrotikNetworkIpPoolLeaseProbe implements NetworkIpPoolLeaseProbe {

    public static final String SOURCE = "MIKROTIK_DHCP_LEASES";
    private static final int MAX_ERROR_LENGTH = 200;

    private final MikrotikClientManager mikrotikClientManager;

    @Override
    public PoolProbeResult probeLeases(NetworkIpPoolRow pool) {
        Instant sampledAt = Instant.now();
        if (pool.networkDeviceId() == null
                || isBlank(pool.deviceIpAddress())
                || isBlank(pool.deviceUsername())
                || isBlank(pool.devicePassword())) {
            return PoolProbeResult.noDevice(SOURCE, sampledAt);
        }

        int port = pool.devicePort() != null && pool.devicePort() > 0 ? pool.devicePort() : 8728;
        try (MikrotikConnection connection = mikrotikClientManager.openConnection(
                pool.deviceIpAddress(), port, pool.deviceUsername(), pool.devicePassword())) {
            List<Map<String, String>> leases = connection.executeCommand("/ip/dhcp-server/lease/print");
            return PoolProbeResult.ok(SOURCE, activeLeaseAddresses(leases), sampledAt);
        } catch (Exception ex) {
            log.warn("IP pool probe failed for pool {} on device {}: {}",
                    pool.poolName(), pool.deviceName(), ex.getMessage());
            return PoolProbeResult.failed(SOURCE, "Router probe failed: " + truncate(ex.getMessage()), sampledAt);
        }
    }

    /** Addresses of bound, non-disabled leases. */
    static List<String> activeLeaseAddresses(List<Map<String, String>> leases) {
        List<String> addresses = new ArrayList<>();
        for (Map<String, String> lease : leases) {
            String address = lease.get("address");
            if (address == null
                    || !"bound".equalsIgnoreCase(lease.get("status"))
                    || "true".equalsIgnoreCase(lease.get("disabled"))) {
                continue;
            }
            addresses.add(address);
        }
        return addresses;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String truncate(String message) {
        if (message == null) {
            return "unknown error";
        }
        return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH) + "...";
    }
}
