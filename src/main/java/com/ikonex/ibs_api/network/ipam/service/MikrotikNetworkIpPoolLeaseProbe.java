package com.ikonex.ibs_api.network.ipam.service;

import com.ikonex.ibs_api.network.ipam.entity.NetworkIpPoolRow;
import com.ikonex.ibs_api.network.ipam.util.CidrMath;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class MikrotikNetworkIpPoolLeaseProbe implements NetworkIpPoolLeaseProbe {

    private final MikrotikClientManager mikrotikClientManager;

    @Override
    public int countLeases(NetworkIpPoolRow pool) {
        if (pool.networkDeviceId() == null
                || pool.deviceIpAddress() == null
                || pool.deviceUsername() == null
                || pool.devicePassword() == null) {
            return 0;
        }

        int port = pool.devicePort() != null && pool.devicePort() > 0 ? pool.devicePort() : 8728;
        try (MikrotikConnection connection = mikrotikClientManager.openConnection(
                pool.deviceIpAddress(), port, pool.deviceUsername(), pool.devicePassword())) {
            List<Map<String, String>> leases = connection.executeCommand("/ip/dhcp-server/lease/print");
            int count = 0;
            for (Map<String, String> lease : leases) {
                String address = lease.get("address");
                if (address != null && CidrMath.contains(pool.subnet(), address)) {
                    count++;
                }
            }
            return count;
        } catch (Exception ex) {
            log.warn("IP pool probe failed for {} on device {}: {}",
                    pool.poolName(), pool.deviceName(), ex.getMessage());
            return 0;
        }
    }
}
