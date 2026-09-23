package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.network.infrastructure.dto.RouterCapacityResponse;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import java.util.List;

public interface CapacityService {
    List<RouterCapacityResponse> getCapacityMetricsByStation(Long stationIdxno);
    NetworkRouter selectLeastLoadedRouter(Long stationIdxno, String serviceType);
}