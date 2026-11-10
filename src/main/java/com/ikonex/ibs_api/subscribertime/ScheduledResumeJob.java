package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Ends pauses that named their end (owner, 2026-11-10): every minute, the paused hotspot
 * sessions, TVs and PPPoE subscriptions whose resume time has come are resumed with the time
 * they had left, each under its own company, as if a person had pressed Resume. Scheduled jobs
 * run with platform scope, so the due rows of every company are found here.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduledResumeJob {

    private static final String ACTOR = "system:scheduled-resume";

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;
    private final HotspotSessionTimeService hotspotService;
    private final TvCustomerTimeService tvService;
    private final PppoeSubscriptionTimeService pppoeService;
    private final AuditLogService auditLogService;

    private record Due<K>(K id, UUID tenantId) {
    }

    @Scheduled(fixedDelayString = "${subscriber-time.resume-check-ms:60000}",
            initialDelayString = "${subscriber-time.resume-initial-delay-ms:60000}")
    public void resumeDue() {
        List<Due<Long>> hotspot = jdbcTemplate.query("""
                SELECT id, tenant_id FROM hotspot_session
                WHERE session_status = 'PAUSED' AND resume_at IS NOT NULL AND resume_at <= now()
                """, (rs, i) -> new Due<>(rs.getLong("id"), rs.getObject("tenant_id", UUID.class)));
        tenantRunner.forEachByTenantId("job:scheduled-resume", hotspot, Due::tenantId, due -> {
            if (hotspotService.resumeIfDue(due.id())) {
                done("Hotspot Session Resumed", "Resumed hotspot session " + due.id() + " at its scheduled time");
            }
        });

        List<Due<UUID>> tv = jdbcTemplate.query("""
                SELECT id, tenant_id FROM service_entitlements
                WHERE service_type = 'TV' AND status = 'SUSPENDED' AND resume_at IS NOT NULL AND resume_at <= now()
                """, (rs, i) -> new Due<>(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class)));
        tenantRunner.forEachByTenantId("job:scheduled-resume", tv, Due::tenantId, due -> {
            if (tvService.resumeIfDue(due.id())) {
                done("TV Access Resumed", "Resumed TV " + due.id() + " at its scheduled time");
            }
        });

        List<Due<UUID>> pppoe = jdbcTemplate.query("""
                SELECT id, tenant_id FROM pppoe_subscriptions
                WHERE paused_at IS NOT NULL AND resume_at IS NOT NULL AND resume_at <= now()
                """, (rs, i) -> new Due<>(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class)));
        tenantRunner.forEachByTenantId("job:scheduled-resume", pppoe, Due::tenantId, due -> {
            if (pppoeService.resumeIfDue(due.id())) {
                done("PPPoE Subscription Resumed", "Resumed PPPoE subscription " + due.id() + " at its scheduled time");
            }
        });
    }

    private void done(String title, String detail) {
        log.info("[SUBSCRIBER-TIME] {}", detail);
        try {
            auditLogService.log(ACTOR, AuditModules.CUSTOMER, title, AuditModules.Action.POST, detail,
                    "/api/v1/subscriber-time (scheduled resume)", true);
        } catch (RuntimeException e) {
            log.warn("[SUBSCRIBER-TIME] audit line for a scheduled resume not written: {}", e.getMessage());
        }
    }
}
