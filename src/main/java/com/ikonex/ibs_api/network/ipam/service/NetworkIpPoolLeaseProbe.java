package com.ikonex.ibs_api.network.ipam.service;

import com.ikonex.ibs_api.network.ipam.entity.NetworkIpPoolRow;

/** Live DHCP lease sample from the pool's router. Must not throw: failures are a FAILED result. */
public interface NetworkIpPoolLeaseProbe {
    PoolProbeResult probeLeases(NetworkIpPoolRow pool);
}
