package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.CustomerDevice;
import com.ikonex.ibs_api.customer.repository.CustomerDeviceRepository;
import com.ikonex.ibs_api.customer.service.CustomerDeviceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class CustomerDeviceSyncScheduler {

    private final CustomerDeviceRepository customerDeviceRepository;
    private final CustomerDeviceService customerDeviceService;

    @Scheduled(cron = "0 */15 * * * *")
    public void syncDevicesWithBilling() {
        log.info("[Scheduler] Syncing customer MAB devices with billing...");
        customerDeviceRepository.findAll().stream()
                .map(CustomerDevice::getIdxno)
                .forEach(this::syncDevice);
    }

    private void syncDevice(Long deviceIdxno) {
        try {
            customerDeviceService.syncDeviceWithBilling(deviceIdxno);
        } catch (Exception ex) {
            log.warn("Failed to sync customer MAB device {}", deviceIdxno, ex);
        }
    }
}
