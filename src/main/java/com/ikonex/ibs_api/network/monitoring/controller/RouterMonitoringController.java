package com.ikonex.ibs_api.network.monitoring.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.monitoring.entity.RouterHealthSnapshot;
import com.ikonex.ibs_api.network.monitoring.repository.RouterHealthSnapshotRepository;
import com.ikonex.ibs_api.network.monitoring.service.RouterLiveService;
import com.ikonex.ibs_api.network.monitoring.service.RouterTelemetryBroker;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/network/monitoring")
@RequiredArgsConstructor
@RequiresPermission(menu = "NETWORK_ROUTERS")
public class RouterMonitoringController {

    private final RouterHealthSnapshotRepository snapshotRepository;
    private final RouterTelemetryBroker telemetryBroker;
    private final RouterScopeGuard routerScopeGuard;
    private final RouterLiveService routerLiveService;
    private final com.ikonex.ibs_api.network.monitoring.service.RouterHealthHistoryService healthHistoryService;

    @GetMapping("/router/{routerId}/history")
    public ResponseEntity<ApiResponse<Page<RouterHealthSnapshot>>> getHistory(
            @PathVariable Long routerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        routerScopeGuard.require(routerId);
        Page<RouterHealthSnapshot> snapshots = snapshotRepository.findByRouterId(routerId, PageRequest.of(page, size));
        return ResponseFactory.success("Historical telemetry retrieved successfully", snapshots);
    }

    @GetMapping("/router/{routerId}/latest")
    public ResponseEntity<ApiResponse<RouterHealthSnapshot>> getLatest(@PathVariable Long routerId) {
        routerScopeGuard.require(routerId);
        RouterHealthSnapshot latest = snapshotRepository.findLatestByRouterId(routerId);
        if (latest == null) {
            return ResponseFactory.success("No telemetry data available for this router", null);
        }
        return ResponseFactory.success("Latest diagnostic snapshot retrieved", latest);
    }

    @GetMapping(path = "/router/{routerId}/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter getLiveStream(@PathVariable Long routerId) {
        routerScopeGuard.require(routerId);
        SseEmitter emitter = telemetryBroker.subscribe(routerId);
        RouterHealthSnapshot latest = snapshotRepository.findLatestByRouterId(routerId);
        if (latest != null) {
            try {
                emitter.send(SseEmitter.event()
                        .name("telemetry")
                        .id(String.valueOf(latest.getIdxno()))
                        .data(latest));
            } catch (IOException e) {
                emitter.complete();
            }
        }
        return emitter;
    }

    /** Bucketed averages for the charts. range: 1h, 24h, 7d or 30d. */
    @GetMapping("/router/{routerId}/series")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getSeries(
            @PathVariable Long routerId, @RequestParam(defaultValue = "24h") String range) {
        routerScopeGuard.require(routerId);
        return ResponseFactory.success("Telemetry series retrieved", healthHistoryService.series(routerId, range));
    }

    /** Uptime percentage, hourly status strip and outage incidents for the last days (1-30). */
    @GetMapping("/router/{routerId}/reachability")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getReachability(
            @PathVariable Long routerId, @RequestParam(defaultValue = "7") int days) {
        routerScopeGuard.require(routerId);
        return ResponseFactory.success("Reachability retrieved", healthHistoryService.reachability(routerId, days));
    }

    /** Interfaces read live from the router, with a one-second traffic sample per running interface. */
    @GetMapping("/router/{routerId}/interfaces")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getLiveInterfaces(@PathVariable Long routerId) {
        return ResponseFactory.success("Live interfaces retrieved", routerLiveService.interfaces(routerId));
    }

    /** PPPoE and Hotspot sessions active on the router right now. */
    @GetMapping("/router/{routerId}/sessions")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getLiveSessions(@PathVariable Long routerId) {
        return ResponseFactory.success("Live sessions retrieved", routerLiveService.sessions(routerId));
    }
}
