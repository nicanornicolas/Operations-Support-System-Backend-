package com.ikonex.ibs_api.network.monitoring.scheduler;

import com.ikonex.ibs_api.config.SchedulingConfig;
import com.ikonex.ibs_api.network.monitoring.service.RouterTelemetryWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class RouterHealthScheduler {

    private final RouterTelemetryWorker telemetryWorker;

    @Scheduled(scheduler = SchedulingConfig.ROUTER_IO_SCHEDULER, fixedRateString = "${monitoring.telemetry.interval-ms:30000}")
    public void collectTelemetry() {
        log.debug("Triggering scheduled telemetry collection for all routers");
        telemetryWorker.collectTelemetryForAllRouters();
    }
}