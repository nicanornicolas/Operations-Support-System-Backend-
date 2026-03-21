package com.ikonex.ibs_api.networkdevice.scheduler;

import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class SessionExpiryScheduler {

    private final HotspotSessionService sessionService;

    @Scheduled(fixedDelay = 300_000)
    public void expireSessions() {
        log.debug("[Scheduler] Checking for expired hotspot sessions...");
        sessionService.expireOldSessions();
    }
}