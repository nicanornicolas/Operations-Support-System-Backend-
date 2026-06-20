package com.ikonex.ibs_api.networkdevice.scheduler;

import java.util.List;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;

@Component
public class DeviceStatusScheduler
{
    private final NetworkDeviceRepository deviceRepository;
    private final NetworkDeviceService networkDeviceService;

    public DeviceStatusScheduler(NetworkDeviceRepository deviceRepository,NetworkDeviceService networkDeviceService)
    {
        this.deviceRepository = deviceRepository;
        this.networkDeviceService = networkDeviceService;
    }

    @Scheduled(fixedDelay = 30000)
    public void refreshDeviceStatus()
    {
        try
        {
            List<NetworkDevice> devices = deviceRepository.findAll();

            for (NetworkDevice device : devices)
            {
                try
                {
                    if ("MIKROTIK".equalsIgnoreCase(device.getDeviceType()))
                    {
                        networkDeviceService.refreshDeviceCache(device);
                    }
                }
                catch (Exception ex)
                {
                    System.err.println("Failed to refresh device "+ device.getId()+ " : "+ ex.getMessage());
                    ex.printStackTrace();
                }
            }
        }
        catch (Exception ex)
        {
            ex.printStackTrace();
        }
    }
}