package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.networkdevice.dto.HotspotAccountingRequest;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class RadAcctIngestService {
    private static final long LOCK_ID = 2026080303L;
    private static final String WATERMARK_KEY = "radacct.ingest.watermark";
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final JdbcTemplate jdbcTemplate;
    private final HotspotSessionService hotspotSessionService;

    @Scheduled(fixedDelay = 10_000)
    public void ingestRadacct() {
        if (!tryLock()) {
            log.debug("[RadAcct-Ingest] Skipped because another instance holds the lock");
            return;
        }
        try {
            LocalDateTime watermark = readWatermark();
            List<RadAcctRow> rows;
            try {
                rows = jdbcTemplate.query("""
                        SELECT username, acctsessionid, callingstationid, framedipaddress,
                               %s AS acctinputoctets, %s AS acctoutputoctets,
                               acctstarttime, acctstoptime,
                               acctupdatetime, acctsessiontime, acctterminatecause
                        FROM radacct
                        WHERE acctupdatetime > ?
                        ORDER BY acctupdatetime ASC
                        LIMIT 500
                        """.formatted(com.ikonex.ibs_api.radius.RadacctByteMath.INPUT_TOTAL_PG,
                        com.ikonex.ibs_api.radius.RadacctByteMath.OUTPUT_TOTAL_PG),
                        (rs, rowNum) -> new RadAcctRow(
                                rs.getString("username"),
                                rs.getString("acctsessionid"),
                                rs.getString("callingstationid"),
                                rs.getString("framedipaddress"),
                                rs.getLong("acctinputoctets"),
                                rs.getLong("acctoutputoctets"),
                                rs.getObject("acctstarttime", LocalDateTime.class),
                                rs.getObject("acctstoptime", LocalDateTime.class),
                                rs.getObject("acctupdatetime", LocalDateTime.class),
                                rs.getLong("acctsessiontime"),
                                rs.getString("acctterminatecause")
                        ),
                        watermark);
            } catch (Exception ex) {
                log.debug("[RadAcct-Ingest] radacct table unavailable, skipping ingest: {}", ex.getMessage());
                return;
            }
            LocalDateTime last = watermark;
            for (RadAcctRow row : rows) {
                processRow(row);
                if (row.acctUpdateTime() != null) {
                    last = row.acctUpdateTime();
                }
            }
            if (!rows.isEmpty()) {
                writeWatermark(last);
                log.info("[RadAcct-Ingest] Processed {} rows through watermark {}", rows.size(), last);
            }
        } finally {
            unlock();
        }
    }

    public void ingestWebhook(HotspotAccountingRequest request) {
        hotspotSessionService.handleRadiusAccounting(request);
    }

    private void processRow(RadAcctRow row) {
        HotspotAccountingRequest request = new HotspotAccountingRequest();
        request.setUsername(row.username());
        request.setAcctSessionId(row.sessionId());
        request.setCallingStationId(row.callingStationId());
        request.setFramedIpAddress(row.framedIpAddress());
        request.setAcctInputOctets(row.inputOctets());
        request.setAcctOutputOctets(row.outputOctets());
        if (row.stopTime() != null) {
            request.setAcctStatusType("Stop");
        } else if (row.sessionTime() > 0) {
            request.setAcctStatusType("Interim-Update");
        } else {
            request.setAcctStatusType("Start");
        }
        try {
            hotspotSessionService.handleRadiusAccounting(request);
        } catch (Exception ex) {
            log.debug("[RadAcct-Ingest] No hotspot session matched username {}: {}", row.username(), ex.getMessage());
        }
    }

    private LocalDateTime readWatermark() {
        try {
            String value = jdbcTemplate.queryForObject(
                    "SELECT item_code FROM sys_parameters WHERE param_code = ?",
                    String.class,
                    WATERMARK_KEY);
            if (value != null && !value.isBlank()) {
                return LocalDateTime.parse(value);
            }
        } catch (Exception ignored) {
        }
        return LocalDateTime.now(EAT_ZONE).minusDays(1);
    }

    private void writeWatermark(LocalDateTime watermark) {
        String value = watermark.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        jdbcTemplate.update("""
                INSERT INTO sys_parameters (idxno, param_code, param_name, param_cat, item_code)
                VALUES ((SELECT COALESCE(MAX(idxno), 0) + 1 FROM sys_parameters), ?, ?, ?, ?)
                ON CONFLICT (param_code) WHERE param_code IS NOT NULL
                DO UPDATE SET item_code = EXCLUDED.item_code
                """, WATERMARK_KEY, "RADIUS accounting ingest watermark", "RADIUS", value);
    }

    private boolean tryLock() {
        try {
            Boolean locked = jdbcTemplate.queryForObject("SELECT pg_try_advisory_lock(?)", Boolean.class, LOCK_ID);
            return Boolean.TRUE.equals(locked);
        } catch (Exception ex) {
            log.warn("[RadAcct-Ingest] Advisory lock unavailable, running without distributed lock: {}", ex.getMessage());
            return true;
        }
    }

    private void unlock() {
        try {
            jdbcTemplate.queryForObject("SELECT pg_advisory_unlock(?)", Boolean.class, LOCK_ID);
        } catch (Exception ex) {
            log.warn("[RadAcct-Ingest] Advisory unlock failed: {}", ex.getMessage());
        }
    }

    private record RadAcctRow(String username, String sessionId, String callingStationId, String framedIpAddress,
                              Long inputOctets, Long outputOctets, LocalDateTime startTime, LocalDateTime stopTime,
                              LocalDateTime acctUpdateTime, long sessionTime, String terminateCause) {
    }
}
