package com.ikonex.ibs_api.networkdevice.scheduler;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.annotation.PostConstruct;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;

@Component
public class DeviceStatusScheduler
{
    private static final Logger log = LoggerFactory.getLogger(DeviceStatusScheduler.class);

    private final NetworkDeviceRepository deviceRepository;
    private final NetworkDeviceService networkDeviceService;

    public DeviceStatusScheduler(
            NetworkDeviceRepository deviceRepository,
            NetworkDeviceService networkDeviceService)
    {
        this.deviceRepository = deviceRepository;
        this.networkDeviceService = networkDeviceService;
    }

    @PostConstruct
    public void init()
    {
        log.info("DeviceStatusScheduler LOADED");
    }

    @Scheduled(initialDelay = 10000, fixedDelay = 30000)
    public void refreshDeviceStatus()
    {
        log.info("DeviceStatusScheduler RUNNING : {}", LocalDateTime.now());

        try
        {
            List<NetworkDevice> devices = deviceRepository.findAll();

            log.info("Found {} device(s)", devices.size());

            for (NetworkDevice device : devices)
            {
                try
                {
                    log.debug("Processing Device ID={}, Name={}, Type={}",
                            device.getId(), device.getName(), device.getDeviceType());

                    if ("MIKROTIK".equalsIgnoreCase(device.getDeviceType()))
                    {
                        networkDeviceService.refreshDeviceCache(device);

                        log.info("SUCCESS: Device {} updated", device.getId());
                    }
                    else
                    {
                        log.debug("SKIPPED: Device {} is not MikroTik", device.getId());
                    }
                }
                catch (Exception ex)
                {
                    log.error("FAILED: Device {}", device.getId(), ex);
                }
            }
        }
        catch (Exception ex)
        {
            log.error("Scheduler failed", ex);
        }
    }
}
