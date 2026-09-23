package com.ikonex.ibs_api.networkdevice.scheduler;

import jakarta.annotation.PostConstruct;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;

@Component
public class DeviceStatusScheduler
{
    private static final Logger log = LoggerFactory.getLogger(DeviceStatusScheduler.class);

    @PostConstruct
    public void init()
    {
        log.info("DeviceStatusScheduler disabled; DeviceHealthScheduler is the sole health-state writer");
    }
}
