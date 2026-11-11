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
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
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
        // read here, for every company: RADIUS rows carry the router's company, which is not always
        // the purchase's, and each purchase below is handled under its own company
        java.util.Map<Long, LocalDateTime> signedIn = firstSignInsAfterPayment(due);
        tenantRunner.forEachByCompany("job:hotspot-session-expiry", due,
                HotspotSession::getCompanyId,
                session -> sessionService.expireOrStartAtSignIn(session, now, signedIn.get(session.getId())));
    }

    /**
     * For each purchase still waiting for its first sign-in: when it was first signed in after
     * payment and before the deadline, on its own logins (voucher code, MAC or phone). A device
     * online on another purchase's code is that purchase's use, not this one's. Missing: never.
     */
    java.util.Map<Long, LocalDateTime> firstSignInsAfterPayment(java.util.List<HotspotSession> due) {
        java.util.Map<Long, LocalDateTime> result = new java.util.HashMap<>();
        for (HotspotSession session : due) {
            if (!Boolean.TRUE.equals(session.getAwaitsFirstSignIn()) || session.getStartedAt() == null
                    || session.getExpiresAt() == null) {
                continue;
            }
            String mac = session.getMacAddress() == null ? "" : session.getMacAddress();
            try {
                LocalDateTime at = jdbcTemplate.query("""
                        SELECT min(GREATEST(acctstarttime, ?)) FROM radacct
                        WHERE acctstarttime <= ?
                          AND COALESCE(acctstoptime, acctupdatetime, acctstarttime) >= ?
                          AND (username = ? OR upper(username) = upper(?) OR username = ?)
                        """, rs -> rs.next() ? rs.getObject(1, LocalDateTime.class) : null,
                        session.getStartedAt(), session.getExpiresAt(), session.getStartedAt(),
                        session.getVoucherCode(), mac, session.getClientPhone() == null ? "" : session.getClientPhone());
                if (at != null) {
                    result.put(session.getId(), at);
                }
            } catch (RuntimeException ex) {
                log.warn("[Scheduler] RADIUS sign-in check failed for session {}: {}", session.getId(), ex.getMessage());
            }
        }
        return result;
    }
}