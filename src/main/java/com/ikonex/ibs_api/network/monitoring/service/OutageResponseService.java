package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.notification.staffalerts.RouterStaffAlerts;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlert;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Acts on the outages {@link RouterOutageTracker} records (outage plan, phases 2 and 3).
 * <ul>
 *   <li><b>Protect.</b> While a router is in an outage, hotspot sessions on it are not
 *       expired, so the time can be given back when the cause is known.</li>
 *   <li><b>Give back.</b> When the outage is closed and the router is found to have
 *       restarted (power cut), every session that was running when it began has its expiry
 *       moved later by the length of the outage. The customer therefore has, from the
 *       moment service returns, exactly the time they had left when it stopped. A session
 *       cannot gain more than it had left. An outage where the router stayed on gives
 *       nothing back.</li>
 *   <li><b>Tell.</b> Ten minutes into an outage that is still open, one SMS goes to each
 *       phone number with a running session on that router.</li>
 * </ul>
 * Hotspot sessions only. PPPoE customers are compensated in days from the existing
 * outage compensation screen.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OutageResponseService {

    private static final String EAT_NOW = "(now() AT TIME ZONE 'Africa/Nairobi')";

    /** Owner's wording, 2026-10-07. */
    private static final String DEFAULT_OUTAGE_SMS = "Mteja mpendwa, Tunaomba radhi kwa hitilafu ya mtandao "
            + "inayoshuhudiwa kwa sasa. Mafundi wetu wanafanya kila juhudi kutatua changamoto hii haraka "
            + "iwezekanavyo. Tafadhali fahamu kuwa muda wote wa intaneti uliopotea utafidiwa punde tu huduma "
            + "itakaporejea. Asante kwa uvumilivu wako.";

    /** Owner's wording, 2026-10-08. Sent only to customers whose time was actually given back. */
    private static final String DEFAULT_RESTORED_SMS = "Mteja mpendwa, Tunafurahi kukufahamisha kuwa huduma ya "
            + "mtandao wa Hotspot imerejea kawaida na muda wako uliopotea umefidiwa. Tunaomba radhi tena kwa "
            + "usumbufu uliojitokeza na asante sana kwa uvumilivu wako. Furahia huduma!";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final TenantRunner tenantRunner;
    private final HotspotSessionRepository sessionRepository;
    private final HotspotSessionService sessionService;
    private final SmsService smsService;
    private final StaffAlertService staffAlerts;
    private final RouterStaffAlerts routerStaffAlerts;

    @Value("${outage.credit.enabled:${OUTAGE_CREDIT_ENABLED:true}}")
    private boolean creditEnabled;

    /** Sessions stop being protected when an outage has been open this long. */
    @Value("${outage.credit.protect-max-days:7}")
    private int protectMaxDays;

    @Value("${outage.sms.enabled:${OUTAGE_SMS_ENABLED:true}}")
    private boolean smsEnabled;

    @Value("${outage.sms.after-minutes:10}")
    private int smsAfterMinutes;

    @Value("${outage.sms.text:}")
    private String outageSmsText;

    /** Replaces the owner's "service is back" wording when set. */
    @Value("${outage.sms.restored-text:${OUTAGE_SMS_RESTORED_TEXT:}}")
    private String restoredSmsText;

    /**
     * The "router down" staff alert when an outage has lasted outage.sms.after-minutes: email to
     * the company's admins, the station's staff and the router's investor; SMS to the admins.
     */
    @Value("${outage.admin-alert.enabled:${OUTAGE_ADMIN_ALERT_ENABLED:true}}")
    boolean adminAlertEnabled = true;

    @Value("${outage.sms.restored.enabled:${OUTAGE_SMS_RESTORED_ENABLED:true}}")
    private boolean restoredSmsEnabled;

    /** PPPoE customers homed on the router also get the outage SMS (owner decision 2026-10-25). */
    @Value("${outage.sms.pppoe.enabled:${OUTAGE_SMS_PPPOE_ENABLED:true}}")
    boolean pppoeSmsEnabled = true;

    /** How far back outages credited before the ledger are checked for sessions their credit missed. */
    @Value("${outage.credit.missed-backfill-days:30}")
    int missedBackfillDays = 30;

    /**
     * Sessions that hold paid time: running, or ended by a router Stop while their time was still
     * running (before November 2026; still signed in to RADIUS, no data limit). A session staff
     * disconnected, or cut at its data limit, has no RADIUS login and holds nothing.
     */
    private static final String HOLDS_PAID_TIME = """
            (s.session_status = 'ACTIVE'
             OR (s.session_status = 'DISCONNECTED'
                 AND EXISTS (SELECT 1 FROM radcheck r WHERE r.username = s.voucher_code)
                 AND NOT EXISTS (SELECT 1 FROM radcheck r WHERE r.username = s.voucher_code AND r.attribute = 'Max-Octets')))""";

    private static final String SHIFT_COLUMNS = """
            s.id,
            CEIL(EXTRACT(EPOCH FROM (o.resolved_at - o.started_at)) / 60.0)::int AS shift_minutes,
            CEIL(LEAST(EXTRACT(EPOCH FROM (o.resolved_at - o.started_at)),
                       EXTRACT(EPOCH FROM (s.expires_at - o.started_at))) / 60.0)::int AS credit_minutes""";

    private record PendingOutage(UUID id, long routerId, String cause, boolean stale) {
    }

    private record SessionShift(long sessionId, int shiftMinutes, int creditMinutes) {
    }

    // ── scheduled work ────────────────────────────────────────────────────

    @Scheduled(fixedDelayString = "${outage.response.interval-ms:60000}", initialDelayString = "${outage.response.initial-delay-ms:90000}")
    public void run() {
        if (!creditEnabled && !smsEnabled && !adminAlertEnabled) {
            return;
        }
        tenantRunner.forEachTenant("job:outage-response", company -> {
            if (smsEnabled || adminAlertEnabled) {
                sendOutageSms(company.getCode());
            }
            if (creditEnabled) {
                settleClosedOutages(company.getCode());
                creditMissedSessions(company.getCode());
            }
        });
    }

    private void sendOutageSms(String companyCode) {
        List<UUID> due = jdbcTemplate.queryForList("""
                SELECT id FROM network_outages
                WHERE lower(company_id) = lower(?) AND status = 'IN_PROGRESS' AND detected_by = 'PROBE'
                  AND outage_sms_at IS NULL
                  AND started_at <= %1$s - make_interval(mins => ?)
                  AND started_at > %1$s - interval '6 hours'
                """.formatted(EAT_NOW), UUID.class, companyCode, smsAfterMinutes);
        for (UUID outageId : due) {
            // claimed first: a failure half way must not text the same people again next minute
            if (jdbcTemplate.update("UPDATE network_outages SET outage_sms_at = now() WHERE id = ? AND outage_sms_at IS NULL",
                    outageId) == 0) {
                continue;
            }
            if (adminAlertEnabled) {
                alertStaff(outageId, companyCode);
            }
            if (!smsEnabled) {
                continue;
            }
            String text = outageSmsText == null || outageSmsText.isBlank() ? DEFAULT_OUTAGE_SMS : outageSmsText.trim();
            int queued = queueToAffected(outageId, companyCode, text, "SITE_OUTAGE", "outage:");
            jdbcTemplate.update("UPDATE network_outages SET outage_sms_count = ? WHERE id = ?", queued, outageId);
            log.warn("[OUTAGE] outage {} ({}): outage SMS queued to {} phone number(s)", outageId, companyCode, queued);
        }
    }

    private void settleClosedOutages(String companyCode) {
        List<PendingOutage> pending = jdbcTemplate.query("""
                SELECT id, router_idxno, cause, resolved_at < %s - interval '24 hours' AS stale
                FROM network_outages
                WHERE lower(company_id) = lower(?) AND status = 'RESOLVED' AND detected_by = 'PROBE'
                  AND credit_status IS NULL
                """.formatted(EAT_NOW), (rs, i) -> new PendingOutage(rs.getObject("id", UUID.class),
                rs.getLong("router_idxno"), rs.getString("cause"), rs.getBoolean("stale")), companyCode);
        for (PendingOutage outage : pending) {
            try {
                if ("POWER_LOSS".equals(outage.cause())) {
                    applyCredit(outage.id(), companyCode);
                } else if ("LINK_LOSS".equals(outage.cause()) || outage.stale()) {
                    // router stayed on, or its uptime was never read: nothing is given back
                    decide(outage.id(), "NOT_ELIGIBLE", "system");
                }
            } catch (RuntimeException ex) {
                log.error("[OUTAGE] could not settle outage {}: {}", outage.id(), ex.getMessage(), ex);
            }
        }
    }

    // ── give back ─────────────────────────────────────────────────────────

    private void applyCredit(UUID outageId, String companyCode) {
        int[] totals = transactionTemplate.execute(tx -> {
            // the row lock makes this safe against a second run and against an administrator's refusal
            List<String> status = jdbcTemplate.queryForList(
                    "SELECT COALESCE(credit_status, '') FROM network_outages WHERE id = ? FOR UPDATE", String.class, outageId);
            if (status.isEmpty() || !status.get(0).isEmpty()) {
                return null;
            }
            List<SessionShift> shifts = jdbcTemplate.query("""
                    SELECT %s
                    FROM network_outages o
                    JOIN network_device d ON d.router_id = o.router_idxno
                    JOIN hotspot_session s ON s.device_id = d.id
                    WHERE o.id = ?
                      AND %s
                      AND s.expires_at > o.started_at
                      AND COALESCE(s.started_at, s.created_at) < o.started_at
                      AND NOT EXISTS (SELECT 1 FROM hotspot_outage_credits c WHERE c.outage_id = o.id AND c.session_id = s.id)
                    """.formatted(SHIFT_COLUMNS, HOLDS_PAID_TIME), (rs, i) -> new SessionShift(rs.getLong("id"),
                    rs.getInt("shift_minutes"), rs.getInt("credit_minutes")), outageId);
            int sessions = 0;
            long minutes = 0;
            for (SessionShift shift : shifts) {
                HotspotSession session = sessionRepository.findById(shift.sessionId()).orElse(null);
                if (session == null || session.getExpiresAt() == null || shift.shiftMinutes() <= 0) {
                    continue;
                }
                giveBack(session, shift.shiftMinutes(), outageId, "SETTLE");
                jdbcTemplate.update(
                        "UPDATE hotspot_session SET outage_credit_outage_id = ?, outage_credit_minutes = ? WHERE id = ?",
                        outageId, shift.shiftMinutes(), shift.sessionId());
                sessions++;
                minutes += shift.creditMinutes();
            }
            // nothing was missed: every session holding paid time was in the query above
            jdbcTemplate.update("""
                    UPDATE network_outages
                    SET credit_status = 'APPLIED', credited_sessions = ?, credited_minutes = ?,
                        credit_decided_at = now(), credit_decided_by = 'system', missed_credit_checked_at = now()
                    WHERE id = ?
                    """, sessions, minutes, outageId);
            return new int[]{sessions, (int) Math.min(minutes, Integer.MAX_VALUE)};
        });
        if (totals == null) {
            return;
        }
        log.warn("[OUTAGE] outage {} ({}): time given back to {} session(s), {} minute(s) in total",
                outageId, companyCode, totals[0], totals[1]);

        if (smsEnabled && restoredSmsEnabled && totals[0] > 0) {
            String text = restoredSmsText == null || restoredSmsText.isBlank() ? DEFAULT_RESTORED_SMS : restoredSmsText.trim();
            int queued = queueToCredited(outageId, companyCode, text);
            jdbcTemplate.update("UPDATE network_outages SET restored_sms_at = now() WHERE id = ?", outageId);
            log.info("[OUTAGE] outage {}: restored SMS queued to {} phone number(s)", outageId, queued);
        }
    }

    /**
     * Gives back the time an outage's credit missed, once per outage. Until November 2026 a
     * router Stop marked a paid session DISCONNECTED and the credit took only ACTIVE sessions;
     * after a power cut the router's Accounting-On had ended every login on it by the time the
     * credit ran, so most of the site got nothing back.
     * <p>
     * A session whose last recorded credit is for this outage or a later one is left alone:
     * before the ledger only the last credit was kept, so whether it also had this one cannot
     * be told, and giving it twice is worse than not at all. A session that ran out while the
     * time was owed runs again if the time given back reaches past now; otherwise there is
     * nothing left to give and it is only counted.
     */
    private void creditMissedSessions(String companyCode) {
        List<UUID> due = jdbcTemplate.queryForList("""
                SELECT id FROM network_outages
                WHERE lower(company_id) = lower(?) AND detected_by = 'PROBE' AND cause = 'POWER_LOSS'
                  AND credit_status = 'APPLIED' AND missed_credit_checked_at IS NULL
                  AND resolved_at > %s - make_interval(days => ?)
                ORDER BY started_at
                """.formatted(EAT_NOW), UUID.class, companyCode, missedBackfillDays);
        for (UUID outageId : due) {
            try {
                creditMissed(outageId, companyCode);
            } catch (RuntimeException ex) {
                log.error("[OUTAGE] could not give back missed time for outage {}: {}", outageId, ex.getMessage(), ex);
            }
        }
    }

    private void creditMissed(UUID outageId, String companyCode) {
        long[] totals = transactionTemplate.execute(tx -> {
            List<String> status = jdbcTemplate.queryForList("""
                    SELECT credit_status FROM network_outages
                    WHERE id = ? AND missed_credit_checked_at IS NULL FOR UPDATE
                    """, String.class, outageId);
            if (status.isEmpty() || !"APPLIED".equals(status.get(0))) {
                return null;
            }
            List<SessionShift> shifts = jdbcTemplate.query("""
                    SELECT %s
                    FROM network_outages o
                    JOIN network_device d ON d.router_id = o.router_idxno
                    JOIN hotspot_session s ON s.device_id = d.id
                    WHERE o.id = ?
                      AND (%s OR s.session_status = 'EXPIRED')
                      AND s.expires_at > o.started_at
                      AND COALESCE(s.started_at, s.created_at) < o.started_at
                      AND NOT EXISTS (SELECT 1 FROM hotspot_outage_credits c WHERE c.outage_id = o.id AND c.session_id = s.id)
                      AND NOT EXISTS (SELECT 1 FROM network_outages x
                                      WHERE x.id = s.outage_credit_outage_id AND x.started_at >= o.started_at)
                    """.formatted(SHIFT_COLUMNS, HOLDS_PAID_TIME), (rs, i) -> new SessionShift(rs.getLong("id"),
                    rs.getInt("shift_minutes"), rs.getInt("credit_minutes")), outageId);
            LocalDateTime now = BusinessTime.nowEat();
            long sessions = 0;
            long minutes = 0;
            long tooLate = 0;
            for (SessionShift shift : shifts) {
                HotspotSession session = sessionRepository.findById(shift.sessionId()).orElse(null);
                if (session == null || session.getExpiresAt() == null || shift.shiftMinutes() <= 0) {
                    continue;
                }
                if (!"ACTIVE".equals(session.getSessionStatus())
                        && !session.getExpiresAt().plusMinutes(shift.shiftMinutes()).isAfter(now)) {
                    tooLate++;
                    continue;
                }
                giveBack(session, shift.shiftMinutes(), outageId, "MISSED");
                sessions++;
                minutes += shift.creditMinutes();
            }
            jdbcTemplate.update("""
                    UPDATE network_outages
                    SET credited_sessions = credited_sessions + ?, credited_minutes = credited_minutes + ?,
                        missed_credit_checked_at = now()
                    WHERE id = ?
                    """, sessions, minutes, outageId);
            return new long[]{sessions, minutes, tooLate};
        });
        if (totals != null) {
            log.warn("[OUTAGE] outage {} ({}): missed time given back to {} session(s), {} minute(s); "
                    + "{} session(s) ran out too long ago to gain anything", outageId, companyCode, totals[0], totals[1], totals[2]);
        }
    }

    /**
     * Moves the session's end later and records the credit. A session ended by a router Stop,
     * or one that ran out while the time was owed, runs again; its RADIUS login is rewritten
     * with the new end, so the device signs back in by itself.
     */
    private void giveBack(HotspotSession session, int minutes, UUID outageId, String source) {
        session.setExpiresAt(session.getExpiresAt().plusMinutes(minutes));
        if (!"ACTIVE".equals(session.getSessionStatus())) {
            session.setSessionStatus("ACTIVE");
            session.setEndedAt(null);
        }
        sessionRepository.save(session);
        jdbcTemplate.update("""
                INSERT INTO hotspot_outage_credits (outage_id, session_id, tenant_id, minutes, source)
                SELECT ?, id, tenant_id, ?, ? FROM hotspot_session WHERE id = ?
                ON CONFLICT DO NOTHING
                """, outageId, minutes, source, session.getId());
        sessionService.resyncRadius(session);
    }

    private void decide(UUID outageId, String creditStatus, String actor) {
        jdbcTemplate.update("""
                UPDATE network_outages SET credit_status = ?, credit_decided_at = now(), credit_decided_by = ?
                WHERE id = ? AND credit_status IS NULL
                """, creditStatus, actor, outageId);
    }

    // ── tell ──────────────────────────────────────────────────────────────

    /** One SMS per phone number per outage; the dedupe key makes a repeat impossible. */
    private int queueToAffected(UUID outageId, String companyCode, String text, String template, String keyPrefix) {
        List<String> phones = new java.util.ArrayList<>(jdbcTemplate.queryForList("""
                SELECT DISTINCT COALESCE(NULLIF(btrim(s.payer_phone), ''), s.client_phone)
                FROM network_outages o
                JOIN network_device d ON d.router_id = o.router_idxno
                JOIN hotspot_session s ON s.device_id = d.id
                WHERE o.id = ? AND s.session_status = 'ACTIVE' AND s.expires_at > o.started_at
                """, String.class, outageId));
        if (pppoeSmsEnabled) {
            // PPPoE customers homed on this router whose subscription was running when it went down
            phones.addAll(jdbcTemplate.queryForList("""
                    SELECT DISTINCT COALESCE(NULLIF(btrim(u.phone_number), ''), NULLIF(btrim(c.phone_number), ''))
                    FROM network_outages o
                    JOIN network_device d ON d.router_id = o.router_idxno
                    JOIN pppoe_accounts a ON a.network_device_id = d.id AND COALESCE(a.is_active, true)
                    JOIN pppoe_subscriptions p ON p.account_id = a.id AND p.status = 'ACTIVE'
                                              AND (p.expiry_date IS NULL OR p.expiry_date >= o.started_at)
                    LEFT JOIN users u ON u.idxno = a.customer_idxno AND u.deleted_at IS NULL
                    LEFT JOIN customers c ON c.customer_id = a.customer_id
                    WHERE o.id = ?
                    """, String.class, outageId));
        }
        Set<String> seen = new LinkedHashSet<>();
        int queued = 0;
        for (String phone : phones) {
            String normalized = phone == null ? null : PhoneUtil.normalizeLenient(phone);
            if (normalized == null || normalized.isBlank() || !seen.add(normalized)) {
                continue;
            }
            if (smsService.enqueue(new SmsService.SmsRequest(phone, text, template, companyCode, null,
                    keyPrefix + outageId + ":" + normalized)).isPresent()) {
                queued++;
            }
        }
        return queued;
    }

    /**
     * Raises the "router down" staff alert, once per outage (its event key). Waits as long as
     * the customer message, so a router that blinks does not wake anyone. Who is told, and
     * whether by text as well, follows each person's alert settings.
     */
    void alertStaff(UUID outageId, String companyCode) {
        StaffAlert alert = routerStaffAlerts.down(outageId, tenantRunner.tenantIdOf(companyCode), smsAfterMinutes);
        if (alert != null) {
            staffAlerts.raise(alert);
            log.warn("[OUTAGE] outage {} ({}): router-down staff alert raised", outageId, companyCode);
        }
    }

    /** The "service is back" SMS: only phone numbers whose session was given time back for this outage. */
    private int queueToCredited(UUID outageId, String companyCode, String text) {
        List<String> phones = jdbcTemplate.queryForList("""
                SELECT DISTINCT COALESCE(NULLIF(btrim(s.payer_phone), ''), s.client_phone)
                FROM hotspot_outage_credits c JOIN hotspot_session s ON s.id = c.session_id
                WHERE c.outage_id = ? AND c.source = 'SETTLE'
                """, String.class, outageId);
        Set<String> seen = new LinkedHashSet<>();
        int queued = 0;
        for (String phone : phones) {
            String normalized = phone == null ? null : PhoneUtil.normalizeLenient(phone);
            if (normalized == null || normalized.isBlank() || !seen.add(normalized)) {
                continue;
            }
            if (smsService.enqueue(new SmsService.SmsRequest(phone, text, "SITE_RESTORED", companyCode, null,
                    "outage-restored:" + outageId + ":" + normalized)).isPresent()) {
                queued++;
            }
        }
        return queued;
    }

    // ── protect ───────────────────────────────────────────────────────────

    /**
     * Devices whose sessions must not be expired right now, with the start of the outage that
     * protects them: the router is down, or it is back and the credit is not decided yet.
     * A session is protected only if it was still running when that outage began.
     */
    public Map<Long, LocalDateTime> protectedDevices() {
        Map<Long, LocalDateTime> devices = new HashMap<>();
        if (!creditEnabled) {
            return devices;
        }
        jdbcTemplate.query("""
                SELECT d.id AS device_id, min(o.started_at) AS started_at
                FROM network_outages o
                JOIN network_device d ON d.router_id = o.router_idxno
                WHERE o.detected_by = 'PROBE' AND o.closed_by IS NULL AND o.credit_status IS NULL
                  AND ((o.status = 'IN_PROGRESS' AND o.started_at > %1$s - make_interval(days => ?))
                       OR (o.status = 'RESOLVED' AND o.resolved_at > %1$s - interval '2 hours'))
                GROUP BY d.id
                """.formatted(EAT_NOW), rs -> {
            Timestamp started = rs.getTimestamp("started_at");
            if (started != null) {
                devices.put(rs.getLong("device_id"), started.toLocalDateTime());
            }
        }, protectMaxDays);
        return devices;
    }

    /** True when the session must be left running for now. */
    public static boolean isProtected(HotspotSession session, Map<Long, LocalDateTime> protectedDevices) {
        if (protectedDevices.isEmpty() || session.getDevice() == null || session.getExpiresAt() == null) {
            return false;
        }
        LocalDateTime outageStart = protectedDevices.get(session.getDevice().getId());
        return outageStart != null && session.getExpiresAt().isAfter(outageStart);
    }

    // ── administrator actions ─────────────────────────────────────────────

    /**
     * Closes an open outage by hand (a router that was retired, a false alarm). Nothing is
     * given back for it, and it is not reopened until the router has answered again.
     */
    public void closeByHand(UUID outageId, String actor) {
        int closed = jdbcTemplate.update("""
                UPDATE network_outages
                SET status = 'RESOLVED', resolved_at = %1$s, updated_at = %1$s, closed_by = ?,
                    credit_status = 'NOT_ELIGIBLE', credit_decided_at = now(), credit_decided_by = ?
                WHERE id = ? AND status = 'IN_PROGRESS'
                """.formatted(EAT_NOW), actor, actor, outageId);
        if (closed == 0) {
            throw new ApiException("This outage is already closed.", HttpStatus.CONFLICT);
        }
        log.warn("[OUTAGE] outage {} closed by hand by {}", outageId, actor);
    }

    /**
     * Refuses the credit for an outage. If the time was already given back, it is taken back
     * from every session that is still running.
     */
    public int refuseCredit(UUID outageId, String actor) {
        Integer reversed = transactionTemplate.execute(tx -> {
            List<String> status = jdbcTemplate.queryForList(
                    "SELECT COALESCE(credit_status, '') FROM network_outages WHERE id = ? FOR UPDATE", String.class, outageId);
            if (status.isEmpty()) {
                throw new ApiException("Outage not found", HttpStatus.NOT_FOUND);
            }
            if ("REFUSED".equals(status.get(0))) {
                throw new ApiException("The credit for this outage was already refused.", HttpStatus.CONFLICT);
            }
            int count = 0;
            if ("APPLIED".equals(status.get(0))) {
                List<Map<String, Object>> credited = jdbcTemplate.queryForList(
                        "SELECT session_id, minutes FROM hotspot_outage_credits WHERE outage_id = ?", outageId);
                for (Map<String, Object> row : credited) {
                    long sessionId = ((Number) row.get("session_id")).longValue();
                    int minutes = row.get("minutes") == null ? 0 : ((Number) row.get("minutes")).intValue();
                    HotspotSession session = sessionRepository.findById(sessionId).orElse(null);
                    if (session != null && minutes > 0 && session.getExpiresAt() != null
                            && "ACTIVE".equals(session.getSessionStatus())) {
                        session.setExpiresAt(session.getExpiresAt().minusMinutes(minutes));
                        sessionRepository.save(session);
                        sessionService.resyncRadius(session);
                        count++;
                    }
                    jdbcTemplate.update("""
                            UPDATE hotspot_session SET outage_credit_outage_id = NULL, outage_credit_minutes = NULL
                            WHERE id = ? AND outage_credit_outage_id = ?
                            """, sessionId, outageId);
                }
                jdbcTemplate.update("DELETE FROM hotspot_outage_credits WHERE outage_id = ?", outageId);
            }
            jdbcTemplate.update("""
                    UPDATE network_outages
                    SET credit_status = 'REFUSED', credit_decided_at = now(), credit_decided_by = ?
                    WHERE id = ?
                    """, actor, outageId);
            return count;
        });
        log.warn("[OUTAGE] credit for outage {} refused by {}; taken back from {} session(s)", outageId, actor, reversed);
        return reversed == null ? 0 : reversed;
    }
}
