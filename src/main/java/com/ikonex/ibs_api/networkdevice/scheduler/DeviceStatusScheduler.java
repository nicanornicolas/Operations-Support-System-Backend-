package com.ikonex.ibs_api.networkdevice.scheduler;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.annotation.PostConstruct;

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
        System.out.println("==================================================");
        System.out.println("DeviceStatusScheduler LOADED");
        System.out.println("==================================================");
    }

    @Scheduled(initialDelay = 10000, fixedDelay = 30000)
    public void refreshDeviceStatus()
    {
        System.out.println("==================================================");
        System.out.println("DeviceStatusScheduler RUNNING : " + LocalDateTime.now());
        System.out.println("==================================================");

        try
        {
            List<NetworkDevice> devices = deviceRepository.findAll();

            System.out.println("Found " + devices.size() + " device(s)");

            for (NetworkDevice device : devices)
            {
                try
                {
                    System.out.println(
                            "Processing Device ID="
                            + device.getId()
                            + ", Name="
                            + device.getName()
                            + ", Type="
                            + device.getDeviceType());

                    if ("MIKROTIK".equalsIgnoreCase(device.getDeviceType()))
                    {
                        networkDeviceService.refreshDeviceCache(device);

                        System.out.println(
                                "SUCCESS: Device "
                                + device.getId()
                                + " updated");
                    }
                    else
                    {
                        System.out.println(
                                "SKIPPED: Device "
                                + device.getId()
                                + " is not MikroTik");
                    }
                }
                catch (Exception ex)
                {
                    System.err.println(
                            "FAILED: Device "
                            + device.getId());

                    ex.printStackTrace();
                }
            }
        }
        catch (Exception ex)
        {
            System.err.println("Scheduler failed");

            ex.printStackTrace();
        }
    }
}