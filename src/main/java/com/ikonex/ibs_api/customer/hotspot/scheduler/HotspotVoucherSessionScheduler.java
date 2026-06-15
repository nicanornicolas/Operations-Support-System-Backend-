package com.ikonex.ibs_api.customer.hotspot.scheduler;

import com.ikonex.ibs_api.customer.hotspot.service.HotspotVoucherSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class HotspotVoucherSessionScheduler {

    private final HotspotVoucherSessionService sessionService;

    @Scheduled(fixedRate = 60000) // Every 1 minute
    public void checkExpiredSessions() {
        log.debug("[Hotspot-Scheduler] Checking for expired sessions...");
        try {
            sessionService.expireSessions();
        } catch (Exception e) {
            log.error("[Hotspot-Scheduler] Error in session expiry job: {}", e.getMessage());
        }
    }
}
