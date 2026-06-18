package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotReconciliationService {

    private final HotspotSessionRepository sessionRepository;
    private final JdbcTemplate jdbcTemplate;

    @Scheduled(fixedRate = 600000)
    public void reconcileSessions() {
        log.info("[Hotspot-Reconciliation] Starting orphan session check...");

        String sql = """
            SELECT hs.id, hs.voucher_code, hs.mac_address
            FROM hotspot_session hs
            JOIN radacct ra ON hs.voucher_code = ra.username
            WHERE hs.session_status = 'ACTIVE'
              AND ra.acctstoptime IS NOT NULL
              AND ra.acctstoptime > NOW() - INTERVAL '15 minutes'
            """;

        List<Map<String, Object>> orphanSessions = jdbcTemplate.queryForList(sql);
        for (Map<String, Object> row : orphanSessions) {
            Long id = ((Number) row.get("id")).longValue();
            String voucher = (String) row.get("voucher_code");
            String mac = (String) row.get("mac_address");
            log.warn("[Hotspot-Reconciliation] Found orphan session: ID={}, Voucher={}, MAC={}", id, voucher, mac);
        }

        log.info("[Hotspot-Reconciliation] Check complete. Found {} orphan sessions.", orphanSessions.size());
    }
}