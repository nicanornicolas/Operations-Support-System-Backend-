package com.ikonex.ibs_api.network.ipam.service;

import com.ikonex.ibs_api.network.ipam.entity.NetworkIpPoolRow;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reads /ip/dhcp-server/lease on a pool's router, once per device (the caller caches
 * per device and applies each pool's subnet). A lease counts as in use only when it
 * is bound and not disabled: waiting, offered, expired and disabled leases, and
 * static bindings that are not currently bound, do not occupy an address.
 * <p>
 * Connect and read are bounded by {@code ibs.ipam.router-probe-timeout-ms} (default
 * 3000 ms). Failures return a fixed error code; the router address, port and driver
 * message go only to the log line (which carries the request id via MDC).
 */
@Service
@Slf4j
public class MikrotikNetworkIpPoolLeaseProbe implements NetworkIpPoolLeaseProbe {

    public static final String SOURCE = "MIKROTIK_DHCP_LEASES";

    private final MikrotikClientManager mikrotikClientManager;
    private final int timeoutMs;

    public MikrotikNetworkIpPoolLeaseProbe(MikrotikClientManager mikrotikClientManager,
                                           @Value("${ibs.ipam.router-probe-timeout-ms:3000}") int timeoutMs) {
        this.mikrotikClientManager = mikrotikClientManager;
        this.timeoutMs = Math.max(500, timeoutMs);
    }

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
        try (MikrotikConnection connection = mikrotikClientManager.openConnectionWithTimeout(
                pool.deviceIpAddress(), port, pool.deviceUsername(), pool.devicePassword(), timeoutMs)) {
            List<Map<String, String>> leases = connection.executeCommand("/ip/dhcp-server/lease/print");
            return PoolProbeResult.ok(SOURCE, activeLeaseAddresses(leases), sampledAt);
        } catch (Exception ex) {
            String code = classify(ex);
            log.warn("IP pool probe {} for device {} ({}:{}): {}", code, pool.networkDeviceId(),
                    pool.deviceIpAddress(), port, ex.toString());
            return PoolProbeResult.failed(SOURCE, code, sampledAt);
        }
    }

    /** Maps an exception to a fixed, non-sensitive error code. */
    static String classify(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof SocketTimeoutException || t instanceof ConnectException
                    || t instanceof NoRouteToHostException || t instanceof UnknownHostException) {
                return PoolProbeResult.ROUTER_UNREACHABLE;
            }
            String message = t.getMessage();
            if (message != null && message.startsWith("Authentication failed")) {
                return PoolProbeResult.ROUTER_AUTH_FAILED;
            }
        }
        return PoolProbeResult.PROBE_FAILED;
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
}
