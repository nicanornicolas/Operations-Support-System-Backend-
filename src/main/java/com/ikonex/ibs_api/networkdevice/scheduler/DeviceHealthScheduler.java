package com.ikonex.ibs_api.networkdevice.scheduler;

import com.ikonex.ibs_api.config.SchedulingConfig;
import com.ikonex.ibs_api.networkdevice.service.DeviceHealthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class DeviceHealthScheduler {

    private final DeviceHealthService deviceHealthService;

    @Scheduled(scheduler = SchedulingConfig.ROUTER_IO_SCHEDULER, initialDelay = 10_000, fixedDelayString = "${network-device.health.fixed-delay-ms:30000}")
    public void checkAllDevices() {
        deviceHealthService.refreshAllActiveMikrotikDevices();
    }
}
