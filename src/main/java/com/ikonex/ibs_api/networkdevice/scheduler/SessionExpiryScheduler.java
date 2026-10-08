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
    private final com.ikonex.ibs_api.network.monitoring.service.OutageResponseService outageResponse;

    @Scheduled(fixedDelay = 300_000)
    public void expireSessions() {
        log.debug("[Scheduler] Checking for expired hotspot sessions...");
        LocalDateTime now = BusinessTime.nowEat();
        // Sessions on a router that is in an outage are left running: the time they lose is
        // given back when the router returns, and that needs them to still be active.
        java.util.Map<Long, LocalDateTime> protectedDevices = outageResponse.protectedDevices();
        java.util.List<HotspotSession> due = sessionService.findSessionsToExpire(now).stream()
                .filter(s -> !com.ikonex.ibs_api.network.monitoring.service.OutageResponseService
                        .isProtected(s, protectedDevices))
                .toList();
        tenantRunner.forEachByCompany("job:hotspot-session-expiry", due,
                HotspotSession::getCompanyId, session -> sessionService.expireSession(session, now));
    }
}