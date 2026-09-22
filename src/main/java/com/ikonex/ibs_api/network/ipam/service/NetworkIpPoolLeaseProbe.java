package com.ikonex.ibs_api.network.ipam.service;

import com.ikonex.ibs_api.network.ipam.entity.NetworkIpPoolRow;

public interface NetworkIpPoolLeaseProbe {
    int countLeases(NetworkIpPoolRow pool);
}
