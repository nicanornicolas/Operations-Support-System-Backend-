package com.ikonex.ibs_api.networkdevice.scheduler;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;


@Slf4j
@Component
@RequiredArgsConstructor
public class DeviceHealthScheduler {

    private final NetworkDeviceRepository deviceRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;
    private final SessionRecoveryService sessionRecoveryService;

    @Scheduled(fixedDelay = 120_000) 
    public void checkAllDevices() {
        List<NetworkDevice> devices = deviceRepository.findByActiveTrue();

        if (devices.isEmpty()) {
            return;
        }

        log.info("[HealthCheck] Checking {} device(s) at {}", devices.size(), LocalDateTime.now());

        for (NetworkDevice device : devices) {
            boolean wasOnline = Boolean.TRUE.equals(device.getOnline());
            boolean isNowOnline = ping(device);
    
            if (wasOnline && !isNowOnline)
            {
                log.warn("[HealthCheck] Device '{}' ({}) went OFFLINE", device.getName(), device.getIpAddress());
            } else if (!wasOnline && isNowOnline) {
                log.info("[HealthCheck] Device '{}' ({}) came back ONLINE — triggering session recovery",
                        device.getName(), device.getIpAddress());
                sessionRecoveryService.recoverSessions(device);
            }
        
            device.setOnline(isNowOnline);
            device.setLastCheckedAt(LocalDateTime.now());
            deviceRepository.save(device);
        }
    }

    
    private boolean ping(NetworkDevice device)
     {
        try {
            String password = aesEncryptionUtil.decrypt(device.getPassword());
            mikrotikClient.connect(device.getIpAddress(), device.getPort(), device.getUsername(), password);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            mikrotikClient.disconnect();
        }
    }
}