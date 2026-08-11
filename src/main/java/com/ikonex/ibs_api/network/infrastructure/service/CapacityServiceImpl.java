package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.infrastructure.dto.RouterCapacityResponse;
import com.ikonex.ibs_api.network.monitoring.entity.RouterHealthSnapshot;
import com.ikonex.ibs_api.network.monitoring.repository.RouterHealthSnapshotRepository;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CapacityServiceImpl implements CapacityService {

    private final NetworkRouterRepository routerRepository;
    private final RouterHealthSnapshotRepository snapshotRepository;

    @Override
    @Transactional(readOnly = true)
    public List<RouterCapacityResponse> getCapacityMetricsByStation(Long stationIdxno) {
        List<NetworkRouter> routers = routerRepository.findByStationIdxno(stationIdxno);
        List<RouterCapacityResponse> metrics = new ArrayList<>();

        for (NetworkRouter router : routers) {
            RouterHealthSnapshot latest = snapshotRepository.findLatestByRouterId(router.getIdxno());

            int activeSessions = latest != null ? (latest.getActivePppoeSessions() + latest.getActiveHotspotSessions()) : 0;
            int cpu = latest != null ? latest.getCpuUsage() : 0;
            int maxSessions = router.getCapacity() != null ? router.getCapacity() : 250;

            double sessionLoad = ((double) activeSessions / maxSessions) * 100;
            double loadFactor = (cpu * 0.4) + (sessionLoad * 0.6);

            String status = loadFactor < 50 ? "HEALTHY"
                    : loadFactor < 80 ? "WARNING"
                    : "CRITICAL";

            metrics.add(RouterCapacityResponse.builder()
                    .id(router.getIdxno())
                    .name(router.getName())
                    .ipAddress(router.getIpAddress())
                    .currentSessions(activeSessions)
                    .maxSessions(maxSessions)
                    .cpuUsage(cpu)
                    .loadFactor(Math.round(loadFactor * 10.0) / 10.0)
                    .healthStatus(status)
                    .build());
        }

        return metrics;
    }

    @Override
    @Transactional(readOnly = true)
    public NetworkRouter selectLeastLoadedRouter(Long stationIdxno, String serviceType) {
        List<NetworkRouter> routers = routerRepository.findByStationIdxno(stationIdxno);

        return routers.stream()
                .filter(r -> Boolean.TRUE.equals(r.getStatus()))
                .filter(r -> "PPPOE".equalsIgnoreCase(serviceType)
                        ? Boolean.TRUE.equals(r.getPppoeEnabled())
                        : Boolean.TRUE.equals(r.getHotspotEnabled()))
                .min(Comparator.comparingDouble(r -> {
                    RouterHealthSnapshot latest = snapshotRepository.findLatestByRouterId(r.getIdxno());
                    int sessions = latest != null ? (latest.getActivePppoeSessions() + latest.getActiveHotspotSessions()) : 0;
                    int cpu = latest != null ? latest.getCpuUsage() : 0;
                    int max = r.getCapacity() != null ? r.getCapacity() : 250;
                    return (cpu * 0.4) + (((double) sessions / max) * 100 * 0.6);
                }))
                .orElseThrow(() -> new ApiException(
                        "No healthy online routers running service " + serviceType + " exist at this POP Station",
                        HttpStatus.SERVICE_UNAVAILABLE
                ));
    }
}