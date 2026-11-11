package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.networkdevice.dto.HotspotAccountingRequest;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class RadAcctIngestService {
    private static final long LOCK_ID = 2026080303L;
    private static final String WATERMARK_KEY = "radacct.ingest.watermark";
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");
    private static final int MAX_CONSECUTIVE_FAILURES = 50;
    /**
     * Lowest sortable radacctid (a bigint, not a uuid), so a legacy timestamp-only
     * watermark re-reads its boundary rows instead of skipping them.
     */
    private static final long CURSOR_FLOOR = 0L;

    private final JdbcTemplate jdbcTemplate;
    private final HotspotSessionService hotspotSessionService;
    private final com.ikonex.ibs_api.radius.service.RadiusTenantResolver radiusTenantResolver;

    @Scheduled(fixedDelay = 10_000)
    public void ingestRadacct() {
        if (!tryLock()) {
            log.debug("[RadAcct-Ingest] Skipped because another instance holds the lock");
            return;
        }
        try {
            IngestCursor cursor = readWatermark();
            List<RadAcctRow> rows;
            try {
                rows = jdbcTemplate.query("""
                        SELECT radacctid, username, acctsessionid, callingstationid, framedipaddress,
                               %s AS acctinputoctets, %s AS acctoutputoctets,
                               acctstarttime, acctstoptime,
                               acctupdatetime, acctsessiontime, acctterminatecause
                        FROM radacct
                        WHERE acctupdatetime IS NOT NULL
                          AND (acctupdatetime, radacctid) > (?, ?)
                        ORDER BY acctupdatetime ASC, radacctid ASC
                        LIMIT 500
                        """.formatted(com.ikonex.ibs_api.radius.RadacctByteMath.INPUT_TOTAL_PG,
                        com.ikonex.ibs_api.radius.RadacctByteMath.OUTPUT_TOTAL_PG),
                        (rs, rowNum) -> new RadAcctRow(
                                rs.getLong("radacctid"),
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
                        cursor.timestamp(), cursor.radacctId());
            } catch (Exception ex) {
                log.debug("[RadAcct-Ingest] radacct table unavailable, skipping ingest: {}", ex.getMessage());
                return;
            }
            IngestCursor last = cursor;
            int consecutiveFailures = 0;
            boolean stopped = false;
            for (RadAcctRow row : rows) {
                if (stopped) {
                    break;
                }
                // each record is applied under the company of the router that reported it
                UUID routerTenant = radiusTenantResolver.forRadacctRow(row.id(), row.username(), row.callingStationId());
                RowOutcome outcome = radiusTenantResolver.call(routerTenant, "job:radacct-ingest", () -> processRow(row));
                if (outcome == RowOutcome.SKIPPED_PERMANENT) {
                    // a purchase booked to another company than its router's is invisible under the
                    // router's company: its first sign-in went unrecorded and the package ended at
                    // the sign-in deadline while the customer was online (10-11 Nov 2026)
                    UUID purchaseTenant = radiusTenantResolver.forHotspotPurchase(row.username(), row.callingStationId());
                    if (purchaseTenant != null && !purchaseTenant.equals(routerTenant)) {
                        outcome = radiusTenantResolver.call(purchaseTenant, "job:radacct-ingest", () -> processRow(row));
                    }
                }
                if (outcome == RowOutcome.SKIPPED_PERMANENT) {
                    consecutiveFailures = 0;
                } else {
                    consecutiveFailures++;
                }
                if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    // A permanently unresolvable username at the head of the queue would
                    // otherwise stall ingest forever. Skip past it and keep the watermark
                    // moving; the affected sessions are logged and visible in the UI.
                    log.warn("[RadAcct-Ingest] Breaker tripped after {} consecutive failures, skipping ahead",
                            MAX_CONSECUTIVE_FAILURES);
                    stopped = true;
                }
                if (outcome != RowOutcome.FAILED) {
                    if (row.acctUpdateTime() != null) {
                        last = new IngestCursor(row.acctUpdateTime(), row.id());
                    }
                } else {
                    // Never advance past a row that failed: it must be retried on the next
                    // cycle, otherwise the failure becomes permanent byte-counter loss.
                    stopped = true;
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

    private RowOutcome processRow(RadAcctRow row) {
        HotspotAccountingRequest request = new HotspotAccountingRequest();
        request.setUsername(row.username());
        request.setAcctSessionId(row.sessionId());
        request.setCallingStationId(row.callingStationId());
        request.setFramedIpAddress(row.framedIpAddress());
        request.setAcctInputOctets(row.inputOctets());
        request.setAcctOutputOctets(row.outputOctets());
        request.setAcctStatusType(classifyRecordType(row));
        try {
            hotspotSessionService.handleRadiusAccounting(request);
            return RowOutcome.APPLIED;
        } catch (ApiException ex) {
            if (ex.getStatus() == HttpStatus.NOT_FOUND) {
                // No hotspot session will ever match this row. Retrying cannot help, so
                // skip it rather than blocking the queue behind it.
                log.warn("[RadAcct-Ingest] No hotspot session matches radacct username {} (acctsessionid={})",
                        row.username(), row.sessionId());
                return RowOutcome.SKIPPED_PERMANENT;
            }
            log.warn("[RadAcct-Ingest] Failed to apply radacct row username={} acctsessionid={}: {}",
                    row.username(), row.sessionId(), ex.getMessage());
            return RowOutcome.FAILED;
        } catch (Exception ex) {
            log.warn("[RadAcct-Ingest] Failed to apply radacct row username={} acctsessionid={}: {}",
                    row.username(), row.sessionId(), ex.getMessage());
            return RowOutcome.FAILED;
        }
    }

    /**
     * Derives the accounting record type from the timestamps, not from acctsessiontime.
     * acctsessiontime is nulled by the radacct sanitizing trigger when the NAS reports a
     * negative duration, and rs.getLong then yields 0 -- which would relabel a genuine
     * Interim-Update as a Start and skip the ACTIVE reactivation branch.
     */
    static String classifyRecordType(RadAcctRow row) {
        if (row.stopTime() != null) {
            return "Stop";
        }
        if (row.acctUpdateTime() != null && row.startTime() != null
                && row.acctUpdateTime().isAfter(row.startTime())) {
            return "Interim-Update";
        }
        return "Start";
    }

    private enum RowOutcome {
        APPLIED,
        FAILED,
        SKIPPED_PERMANENT
    }

    /**
     * Reads the watermark. Tolerates the pre-cursor format: a bare ISO timestamp with no
     * "|radacctid" suffix (or an empty id) is read as that timestamp with the lowest
     * possible id, so an existing deployment re-reads the boundary row rather than
     * skipping everything that shares its acctupdatetime.
     */
    private IngestCursor readWatermark() {
        try {
            String value = jdbcTemplate.queryForObject(
                    "SELECT item_code FROM sys_parameters WHERE param_code = ?",
                    String.class,
                    WATERMARK_KEY);
            if (value != null && !value.isBlank()) {
                int split = value.indexOf('|');
                if (split < 0) {
                    return new IngestCursor(LocalDateTime.parse(value.trim()), CURSOR_FLOOR);
                }
                long id = Long.parseLong(value.substring(split + 1).trim());
                return new IngestCursor(LocalDateTime.parse(value.substring(0, split).trim()), id);
            }
        } catch (Exception ex) {
            log.warn("[RadAcct-Ingest] Could not read the ingest cursor, restarting from 24h ago: {}",
                    ex.getMessage());
        }
        return new IngestCursor(LocalDateTime.now(EAT_ZONE).minusDays(1), CURSOR_FLOOR);
    }

    private void writeWatermark(IngestCursor cursor) {
        String value = cursor.timestamp().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                + "|" + cursor.radacctId();
        jdbcTemplate.update("""
                INSERT INTO sys_parameters (idxno, param_code, param_name, param_cat, item_code)
                VALUES ((SELECT COALESCE(MAX(idxno), 0) + 1 FROM sys_parameters), ?, ?, ?, ?)
                ON CONFLICT (param_code) WHERE param_code IS NOT NULL
                DO UPDATE SET item_code = EXCLUDED.item_code
                """, WATERMARK_KEY, "RADIUS accounting ingest cursor (acctupdatetime|radacctid)", "RADIUS", value);
    }

    /**
     * The ingest position: (acctupdatetime, radacctid).
     *
     * A timestamp alone is not a safe cursor. FreeRADIUS writes several accounting records
     * for a session with an identical acctupdatetime, so "acctupdatetime > :last" combined
     * with \`ORDER BY acctupdatetime LIMIT 500\` permanently skips every row that shares the
     * timestamp of the last row processed -- their byte counters are then never ingested, and
     * because the watermark has already moved past them they are never retried. Including
     * radacctid breaks the tie deterministically.
     */
    record IngestCursor(LocalDateTime timestamp, long radacctId) {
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

    /** Package-private so the ingest classification can be asserted directly in tests. */
    record RadAcctRow(long id, String username, String sessionId, String callingStationId,
                      String framedIpAddress, Long inputOctets, Long outputOctets, LocalDateTime startTime,
                      LocalDateTime stopTime, LocalDateTime acctUpdateTime, long sessionTime,
                      String terminateCause) {
    }
}
