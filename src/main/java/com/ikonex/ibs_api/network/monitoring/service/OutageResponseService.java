package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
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

    /** One SMS to the company's admins (role 01) when an outage has lasted outage.sms.after-minutes. */
    @Value("${outage.admin-alert.enabled:${OUTAGE_ADMIN_ALERT_ENABLED:true}}")
    boolean adminAlertEnabled = true;

    @Value("${outage.sms.restored.enabled:${OUTAGE_SMS_RESTORED_ENABLED:true}}")
    private boolean restoredSmsEnabled;

    /** PPPoE customers homed on the router also get the outage SMS (owner decision 2026-10-25). */
    @Value("${outage.sms.pppoe.enabled:${OUTAGE_SMS_PPPOE_ENABLED:true}}")
    boolean pppoeSmsEnabled = true;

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
                int admins = queueToAdmins(outageId, companyCode);
                log.warn("[OUTAGE] outage {} ({}): router-down alert queued to {} admin(s)", outageId, companyCode, admins);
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
                    SELECT s.id,
                           CEIL(EXTRACT(EPOCH FROM (o.resolved_at - o.started_at)) / 60.0)::int AS shift_minutes,
                           CEIL(LEAST(EXTRACT(EPOCH FROM (o.resolved_at - o.started_at)),
                                      EXTRACT(EPOCH FROM (s.expires_at - o.started_at))) / 60.0)::int AS credit_minutes
                    FROM network_outages o
                    JOIN network_device d ON d.router_id = o.router_idxno
                    JOIN hotspot_session s ON s.device_id = d.id
                    WHERE o.id = ?
                      AND s.session_status = 'ACTIVE'
                      AND s.expires_at > o.started_at
                      AND COALESCE(s.started_at, s.created_at) < o.started_at
                      AND s.outage_credit_outage_id IS DISTINCT FROM o.id
                    """, (rs, i) -> new SessionShift(rs.getLong("id"), rs.getInt("shift_minutes"),
                    rs.getInt("credit_minutes")), outageId);
            int sessions = 0;
            long minutes = 0;
            for (SessionShift shift : shifts) {
                HotspotSession session = sessionRepository.findById(shift.sessionId()).orElse(null);
                if (session == null || session.getExpiresAt() == null || shift.shiftMinutes() <= 0) {
                    continue;
                }
                session.setExpiresAt(session.getExpiresAt().plusMinutes(shift.shiftMinutes()));
                sessionRepository.save(session);
                jdbcTemplate.update(
                        "UPDATE hotspot_session SET outage_credit_outage_id = ?, outage_credit_minutes = ? WHERE id = ?",
                        outageId, shift.shiftMinutes(), shift.sessionId());
                sessionService.resyncRadius(session);
                sessions++;
                minutes += shift.creditMinutes();
            }
            jdbcTemplate.update("""
                    UPDATE network_outages
                    SET credit_status = 'APPLIED', credited_sessions = ?, credited_minutes = ?,
                        credit_decided_at = now(), credit_decided_by = 'system'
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
     * Tells the company's admins (role 01, active, able to sign in) that a router is down,
     * once per outage and phone number. Waits as long as the customer message, so a router
     * that blinks does not wake anyone.
     */
    int queueToAdmins(UUID outageId, String companyCode) {
        String router = jdbcTemplate.query("""
                SELECT r.name FROM network_outages o JOIN network_routers r ON r.idxno = o.router_idxno WHERE o.id = ?
                """, rs -> rs.next() ? rs.getString(1) : null, outageId);
        List<String> phones = jdbcTemplate.queryForList("""
                SELECT DISTINCT phone_number FROM users
                WHERE lower(company_id) = lower(?) AND role = '01' AND deleted_at IS NULL
                  AND COALESCE(isactive, true) AND COALESCE(can_login, true)
                  AND phone_number IS NOT NULL AND btrim(phone_number) <> ''
                """, String.class, companyCode);
        String text = "IBS alert: router " + (router == null ? "" : router + " ") + "has been unreachable for "
                + smsAfterMinutes + " minutes. See Network > Outages.";
        int queued = 0;
        for (String phone : phones) {
            if (smsService.enqueue(new SmsService.SmsRequest(phone, text, "ROUTER_DOWN_ADMIN", companyCode, null,
                    "router-down:" + outageId + ":" + phone.trim())).isPresent()) {
                queued++;
            }
        }
        return queued;
    }

    /** The "service is back" SMS: only phone numbers whose session was given time back for this outage. */
    private int queueToCredited(UUID outageId, String companyCode, String text) {
        List<String> phones = jdbcTemplate.queryForList("""
                SELECT DISTINCT COALESCE(NULLIF(btrim(payer_phone), ''), client_phone)
                FROM hotspot_session WHERE outage_credit_outage_id = ?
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
                        "SELECT id, outage_credit_minutes FROM hotspot_session WHERE outage_credit_outage_id = ?", outageId);
                for (Map<String, Object> row : credited) {
                    long sessionId = ((Number) row.get("id")).longValue();
                    int minutes = row.get("outage_credit_minutes") == null ? 0 : ((Number) row.get("outage_credit_minutes")).intValue();
                    HotspotSession session = sessionRepository.findById(sessionId).orElse(null);
                    if (session != null && minutes > 0 && session.getExpiresAt() != null
                            && "ACTIVE".equals(session.getSessionStatus())) {
                        session.setExpiresAt(session.getExpiresAt().minusMinutes(minutes));
                        sessionRepository.save(session);
                        sessionService.resyncRadius(session);
                        count++;
                    }
                    jdbcTemplate.update(
                            "UPDATE hotspot_session SET outage_credit_outage_id = NULL, outage_credit_minutes = NULL WHERE id = ?",
                            sessionId);
                }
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
