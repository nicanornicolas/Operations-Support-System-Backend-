package com.ikonex.ibs_api.networkdevice.scheduler;

import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class SessionExpiryScheduler {

    private final HotspotSessionService sessionService;
    private final TenantRunner tenantRunner;

    @Scheduled(fixedDelay = 300_000)
    public void expireSessions() {
        log.debug("[Scheduler] Checking for expired hotspot sessions...");
        LocalDateTime now = BusinessTime.nowEat();
        tenantRunner.forEachByCompany("job:hotspot-session-expiry", sessionService.findSessionsToExpire(now),
                HotspotSession::getCompanyId, session -> sessionService.expireSession(session, now));
    }
}