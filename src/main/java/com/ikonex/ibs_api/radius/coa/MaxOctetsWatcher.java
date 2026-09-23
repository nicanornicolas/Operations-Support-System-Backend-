package com.ikonex.ibs_api.radius.coa;

import com.ikonex.ibs_api.customer.service.MikrotikService;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class MaxOctetsWatcher {
    private static final long LOCK_ID = 2026080301L;
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final JdbcTemplate jdbcTemplate;
    private final RadiusCoaService radiusCoaService;
    private final MikrotikService mikrotikService;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final HotspotSessionRepository hotspotSessionRepository;

    @Scheduled(fixedDelay = 60_000)
    public void enforceDataQuotas() {
        if (!tryLock()) {
            log.info("[Quota] Max-Octets watcher skipped because another instance holds the lock");
            return;
        }
        try {
            List<OverQuotaSession> sessions;
            try {
                sessions = findOverQuotaSessions();
            } catch (Exception ex) {
                log.debug("[Quota] radacct/radcheck unavailable, skipping Max-Octets enforcement: {}", ex.getMessage());
                return;
            }
            int ackCount = 0;
            int fallbackCount = 0;
            int errorCount = 0;
            for (OverQuotaSession session : sessions) {
                log.warn("Quota exceeded for user: {} usage={} limit={} sessionId={}",
                        session.username(), session.totalOctets(), session.maxOctets(), session.sessionId());
                String secret = networkDeviceRepository.findByIpAddress(session.nasIpAddress())
                        .map(device -> device.getCoaSecret())
                        .orElse(null);
                CoaResult result = radiusCoaService.disconnectSession(session.username(), session.nasIpAddress(), secret);
                if (result == CoaResult.ACK) {
                    ackCount++;
                } else {
                    fallbackCount++;
                    log.warn("CoA quota disconnect failed for user {} with {}. Falling back to direct MikroTik disconnect.", session.username(), result);
                    try {
                        mikrotikService.disconnectUser(session.username());
                    } catch (Exception ex) {
                        errorCount++;
                        log.warn("Direct MikroTik quota fallback failed for user {}: {}", session.username(), ex.getMessage());
                    }
                }
                closeHotspotSession(session.username(), session.sessionId());
            }
            log.info("[Quota] Max-Octets processed={} coaAck={} fallback={} errors={}",
                    sessions.size(), ackCount, fallbackCount, errorCount);
        } finally {
            unlock();
        }
    }

    private List<OverQuotaSession> findOverQuotaSessions() {
        return jdbcTemplate.query("""
                SELECT ra.username,
                       ra.nasipaddress,
                       %s AS total_octets,
                       CAST(rc.value AS BIGINT) AS max_octets,
                       ra.acctsessionid
                FROM radacct ra
                JOIN radcheck rc ON rc.username = ra.username AND rc.attribute = 'Max-Octets'
                WHERE ra.acctstoptime IS NULL
                  AND %s >= CAST(rc.value AS BIGINT)
                """.formatted(com.ikonex.ibs_api.radius.RadacctByteMath.GRAND_TOTAL_PG,
                com.ikonex.ibs_api.radius.RadacctByteMath.GRAND_TOTAL_PG),
                (rs, rowNum) -> new OverQuotaSession(
                        rs.getString("username"),
                        rs.getString("nasipaddress"),
                        rs.getLong("total_octets"),
                        rs.getLong("max_octets"),
                        rs.getString("acctsessionid")
                ));
    }

    private void closeHotspotSession(String username, String sessionId) {
        hotspotSessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(username).ifPresent(session -> {
            session.setSessionStatus("DISCONNECTED");
            session.setEndedAt(LocalDateTime.now(EAT_ZONE));
            hotspotSessionRepository.save(session);
            log.info("[Quota] Closed hotspot session {} for voucher {} reason=QUOTA_REACHED", sessionId, username);
        });
    }

    private boolean tryLock() {
        try {
            Boolean locked = jdbcTemplate.queryForObject("SELECT pg_try_advisory_lock(?)", Boolean.class, LOCK_ID);
            return Boolean.TRUE.equals(locked);
        } catch (Exception ex) {
            log.warn("[Quota] Advisory lock unavailable, running without distributed lock: {}", ex.getMessage());
            return true;
        }
    }

    private void unlock() {
        try {
            jdbcTemplate.queryForObject("SELECT pg_advisory_unlock(?)", Boolean.class, LOCK_ID);
        } catch (Exception ex) {
            log.warn("[Quota] Advisory unlock failed: {}", ex.getMessage());
        }
    }

    private record OverQuotaSession(String username, String nasIpAddress, long totalOctets, long maxOctets, String sessionId) {
    }
}
