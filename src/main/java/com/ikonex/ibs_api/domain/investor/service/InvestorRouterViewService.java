package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.monitoring.service.RouterHealthHistoryService;
import com.ikonex.ibs_api.network.monitoring.service.RouterOverviewService;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Read-only router page for an investor (owner decision 2026-10-10): figures, charts,
 * uptime and payments of a router the investor currently holds. Nothing that reads or
 * changes the router itself, and no connection details.
 * <p>
 * Investors address a router by its {@code network_device.id}, the id of their router list.
 */
@Service
@RequiredArgsConstructor
public class InvestorRouterViewService {

    private final JdbcTemplate jdbcTemplate;
    private final NetworkRouterRepository networkRouterRepository;
    private final RouterOverviewService overviewService;
    private final RouterHealthHistoryService historyService;

    /**
     * The router behind a device the investor holds now. {@code investorId} null means a
     * platform admin, who may open any device. Not held reads as not found, so an id never
     * confirms another investor's router exists.
     */
    public NetworkRouter require(Long deviceId, UUID investorId) {
        List<Long> routerIds = investorId == null
                ? jdbcTemplate.queryForList("SELECT router_id FROM network_device WHERE id = ?", Long.class, deviceId)
                : jdbcTemplate.queryForList("""
                        SELECT nd.router_id
                        FROM router_ownership_history o
                        JOIN network_device nd ON nd.id = o.router_id
                        WHERE o.router_id = ? AND o.investor_id = ? AND o.end_date IS NULL
                        """, Long.class, deviceId, investorId);
        Long routerId = routerIds.stream().filter(java.util.Objects::nonNull).findFirst()
                .orElseThrow(() -> new ApiException("Router not found", HttpStatus.NOT_FOUND));
        return networkRouterRepository.findById(routerId)
                .orElseThrow(() -> new ApiException("Router not found", HttpStatus.NOT_FOUND));
    }

    /** The staff overview without the router's addresses: investors get no connection details. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> overview(Long deviceId, UUID investorId) {
        Map<String, Object> overview = overviewService.overview(require(deviceId, investorId));
        Map<String, Object> router = (Map<String, Object>) overview.get("router");
        router.remove("ipAddress");
        router.remove("vpnIp");
        return overview;
    }

    public Map<String, Object> series(Long deviceId, UUID investorId, String range) {
        return historyService.series(require(deviceId, investorId).getIdxno(), range);
    }

    public Map<String, Object> reachability(Long deviceId, UUID investorId, int days) {
        return historyService.reachability(require(deviceId, investorId).getIdxno(), days);
    }

    public List<Map<String, Object>> payments(Long deviceId, UUID investorId, int days) {
        return overviewService.payments(require(deviceId, investorId), days);
    }
}
