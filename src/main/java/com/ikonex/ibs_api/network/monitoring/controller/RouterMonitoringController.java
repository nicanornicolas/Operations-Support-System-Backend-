package com.ikonex.ibs_api.network.monitoring.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.monitoring.entity.RouterHealthSnapshot;
import com.ikonex.ibs_api.network.monitoring.repository.RouterHealthSnapshotRepository;
import com.ikonex.ibs_api.network.monitoring.service.RouterTelemetryBroker;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;

@RestController
@RequestMapping("/api/v1/network/monitoring")
@RequiredArgsConstructor
public class RouterMonitoringController {

    private final RouterHealthSnapshotRepository snapshotRepository;
    private final RouterTelemetryBroker telemetryBroker;

    @GetMapping("/router/{routerId}/history")
    public ResponseEntity<ApiResponse<Page<RouterHealthSnapshot>>> getHistory(
            @PathVariable Long routerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Page<RouterHealthSnapshot> snapshots = snapshotRepository.findByRouterId(routerId, PageRequest.of(page, size));
        return ResponseFactory.success("Historical telemetry retrieved successfully", snapshots);
    }

    @GetMapping("/router/{routerId}/latest")
    public ResponseEntity<ApiResponse<RouterHealthSnapshot>> getLatest(@PathVariable Long routerId) {
        RouterHealthSnapshot latest = snapshotRepository.findLatestByRouterId(routerId);
        if (latest == null) {
            return ResponseFactory.success("No telemetry data available for this router", null);
        }
        return ResponseFactory.success("Latest diagnostic snapshot retrieved", latest);
    }

    @GetMapping(path = "/router/{routerId}/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter getLiveStream(@PathVariable Long routerId) {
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
}