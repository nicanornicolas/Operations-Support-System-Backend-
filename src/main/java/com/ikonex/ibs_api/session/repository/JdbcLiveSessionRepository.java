package com.ikonex.ibs_api.session.repository;

import com.ikonex.ibs_api.radius.RadacctByteMath;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Live session reads over RADIUS accounting (PPPoE, TV MAB) and hotspot sessions.
 * <p>
 * Every nullable filter is bound as {@code CAST(? AS varchar)}. A bare
 * {@code ? IS NULL} leaves PostgreSQL unable to infer the parameter type when the
 * JDBC driver sends an untyped null, which fails the whole statement with
 * "could not determine data type of parameter $1": that was the HTTP 500 on
 * {@code GET /api/v1/sessions/live} for every request without a companyId.
 * <p>
 * radacct IP columns are inet when built from the migrations and varchar on the dev
 * DB. {@code HOST()} accepts only inet and a plain cast of inet keeps the "/32", so
 * addresses are read as {@code split_part(CAST(col AS varchar), '/', 1)}.
 */
@Repository
@RequiredArgsConstructor
public class JdbcLiveSessionRepository implements LiveSessionRepository {

    private final JdbcTemplate jdbcTemplate;

    /**
     * A session is online only while the router keeps reporting it: a session that
     * missed this many of its own interim updates (radacct.acctinterval, default
     * 300 s) lost its router or CPE without a Stop (power cut, reboot) and is shown
     * as "lost contact". radacct timestamps are local (EAT) timestamps without
     * zone, so they are compared with LOCALTIMESTAMP, not NOW().
     */
    static final int STALE_AFTER_MISSED_INTERIMS = 3;

    /** Online first, newest first; session_key is unique, so paging is stable. */
    private static final String PAGE_ORDER = "online DESC, connected_at DESC NULLS LAST, session_key ASC";
    private static final String PAGE_ORDER_OUTER =
            "page.online DESC, page.connected_at DESC NULLS LAST, page.session_key ASC";

    /**
     * currentlyConnected counts sessions the router is accounting for now
     * (pppoe + hotspot + tv); paidNotConnected counts hotspot entitlements with no
     * open accounting row. Byte totals cover every listed row that has reported.
     */
    private static final String KPI_COLUMNS = """
                    COUNT(*) FILTER (WHERE online) AS currently_connected,
                    COUNT(*) FILTER (WHERE online AND protocol = 'PPPoE') AS pppoe_count,
                    COUNT(*) FILTER (WHERE online AND protocol = 'Hotspot') AS hotspot_count,
                    COUNT(*) FILTER (WHERE NOT online AND last_seen IS NULL AND offline_since IS NULL) AS paid_not_connected,
                    COUNT(*) FILTER (WHERE NOT online AND last_seen IS NULL AND offline_since IS NOT NULL) AS offline,
                    COUNT(*) FILTER (WHERE NOT online AND last_seen IS NOT NULL) AS lost_contact,
                    COUNT(*) FILTER (WHERE online AND protocol = 'TV_MAB') AS tv_count,
                    COUNT(*) FILTER (WHERE download_bytes IS NULL OR upload_bytes IS NULL) AS without_counters,
                    COALESCE(SUM(download_bytes), 0) AS download_bytes_total,
                    COALESCE(SUM(upload_bytes), 0) AS upload_bytes_total,
                    COALESCE(SUM(download_bytes), 0) + COALESCE(SUM(upload_bytes), 0) AS total_bytes_total
            """;

    @Override
    public List<LiveSessionRow> findLiveSessions(Pageable pageable, String companyId, String stationId) {
        return jdbcTemplate.query(liveSessionsSql() + " ORDER BY " + PAGE_ORDER + " LIMIT ? OFFSET ?",
                (rs, rowNum) -> row(rs),
                scopeArgs(companyId, stationId, pageable.getPageSize(), pageable.getOffset()));
    }

    @Override
    public long countLiveSessions(String companyId, String stationId) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM (" + liveSessionsSql() + ") live",
                Long.class,
                scopeArgs(companyId, stationId));
        return count != null ? count : 0L;
    }

    @Override
    public LiveSessionKpiRow getLiveSessionKpis(String companyId, String stationId) {
        String sql = "SELECT " + KPI_COLUMNS + " FROM (" + liveSessionsSql() + ") live";
        return jdbcTemplate.queryForObject(sql, (rs, rowNum) -> kpis(rs), scopeArgs(companyId, stationId));
    }

    /**
     * The live set is computed once (MATERIALIZED), then summarised and paged from that one result.
     * The summary row is always present; it carries no page columns when the page is empty.
     */
    @Override
    public LivePage findLivePage(Pageable pageable, String companyId, String stationId) {
        String sql = """
                WITH live AS MATERIALIZED (
                %s
                ),
                kpi AS (SELECT %s, COUNT(*) AS total_rows FROM live),
                page AS (SELECT * FROM live ORDER BY %s LIMIT ? OFFSET ?)
                SELECT kpi.*, page.*
                FROM kpi LEFT JOIN page ON TRUE
                ORDER BY %s
                """.formatted(liveSessionsSql(), KPI_COLUMNS, PAGE_ORDER, PAGE_ORDER_OUTER);
        List<LiveSessionRow> rows = new ArrayList<>();
        LiveSessionKpiRow[] summary = new LiveSessionKpiRow[1];
        long[] total = new long[1];
        jdbcTemplate.query(sql, rs -> {
            if (summary[0] == null) {
                summary[0] = kpis(rs);
                total[0] = rs.getLong("total_rows");
            }
            if (rs.getString("session_key") != null) {
                rows.add(row(rs));
            }
        }, scopeArgs(companyId, stationId, pageable.getPageSize(), pageable.getOffset()));
        return new LivePage(rows, total[0], summary[0]);
    }

    private static LiveSessionRow row(ResultSet rs) throws SQLException {
        return new LiveSessionRow(
                rs.getString("subscriber_code"),
                rs.getString("subscriber_name"),
                rs.getString("protocol"),
                rs.getString("device_mac"),
                rs.getString("assigned_ip"),
                rs.getString("router_name"),
                rs.getString("router_management_ip"),
                rs.getString("download_bytes"),
                rs.getString("upload_bytes"),
                toLocalDateTime(rs.getTimestamp("connected_at")),
                toLocalDate(rs.getDate("expiry_date")),
                toLocalDateTime(rs.getTimestamp("expires_at")),
                rs.getObject("session_id") != null ? rs.getLong("session_id") : null,
                rs.getString("phone"),
                rs.getString("package_name"),
                rs.getString("voucher_code"),
                rs.getString("mpesa_receipt"),
                rs.getString("amount_paid"),
                rs.getString("nas_ip"),
                rs.getBoolean("online"),
                toLocalDateTime(rs.getTimestamp("last_seen")),
                toLocalDateTime(rs.getTimestamp("offline_since")));
    }

    private static LiveSessionKpiRow kpis(ResultSet rs) throws SQLException {
        return new LiveSessionKpiRow(
                rs.getLong("currently_connected"),
                rs.getLong("pppoe_count"),
                rs.getLong("hotspot_count"),
                rs.getLong("tv_count"),
                rs.getLong("paid_not_connected"),
                rs.getLong("lost_contact"),
                rs.getLong("offline"),
                rs.getLong("without_counters"),
                rs.getString("download_bytes_total"),
                rs.getString("upload_bytes_total"),
                rs.getString("total_bytes_total"));
    }

    /**
     * Sessions online now per router (network_device.id), under the same rules as the
     * live sessions list and its KPIs: a hotspot session counts on the router it was
     * bought on, a RADIUS session on the router its NAS address belongs to.
     */
    @Override
    public Map<Long, RouterOnline> onlineByRouter(String companyId) {
        String sql = """
                SELECT router_device_id,
                       COUNT(*) AS total,
                       COUNT(*) FILTER (WHERE protocol = 'PPPoE') AS pppoe,
                       COUNT(*) FILTER (WHERE protocol = 'Hotspot') AS hotspot
                FROM (
                %s
                ) live
                WHERE online AND router_device_id IS NOT NULL
                GROUP BY router_device_id
                """.formatted(liveSessionsSql());
        Map<Long, RouterOnline> out = new HashMap<>();
        jdbcTemplate.query(sql, rs -> {
            out.put(rs.getLong("router_device_id"),
                    new RouterOnline(rs.getLong("total"), rs.getLong("pppoe"), rs.getLong("hotspot")));
        }, scopeArgs(companyId, null));
        return out;
    }

    /**
     * Positional arguments for the two scope blocks in {@link #liveSessionsSql()}
     * (company, company, station, station) twice, plus any trailing arguments.
     */
    static Object[] scopeArgs(String companyId, String stationId, Object... trailing) {
        Object[] scope = {companyId, companyId, stationId, stationId,
                companyId, companyId, stationId, stationId};
        Object[] args = new Object[scope.length + trailing.length];
        System.arraycopy(scope, 0, args, 0, scope.length);
        System.arraycopy(trailing, 0, args, scope.length, trailing.length);
        return args;
    }

    /**
     * Two branches, each row listed once:
     * <ul>
     *   <li>RADIUS: open radacct rows (PPPoE, TV MAB, or unlinked rows shown as Hotspot),
     *       except those that belong to a hotspot entitlement listed by the second branch;</li>
     *   <li>Hotspot: redeemed, unexpired ACTIVE hotspot_session rows (the paid entitlement),
     *       joined to their open radacct row if any. online = the router is accounting
     *       traffic for it now; otherwise it is "paid but not connected".</li>
     * </ul>
     * The exclusion in the first branch uses exactly the second branch's entitlement
     * filter, so a session is never listed twice and never dropped from both.
     * <p>
     * Byte counters are NULL (not 0) when never reported: a RADIUS Start record before
     * its first Interim-Update, or a hotspot session with no accounting yet
     * (hotspot_session byte columns are NOT NULL DEFAULT 0, so "never reported" means
     * both are 0 and no radacct row exists for the voucher or MAC). RADIUS values are
     * 64-bit, rollover-corrected ({@code gigawords * 2^32 + octets}).
     */
    static String liveSessionsSql() {
        return """
                SELECT *
                FROM (
                    SELECT
                        ra.username AS subscriber_code,
                        COALESCE(u.full_name, c.full_name, ra.username) AS subscriber_name,
                        CASE
                            WHEN tvd.idxno IS NOT NULL THEN 'TV_MAB'
                            WHEN pa.id IS NOT NULL THEN 'PPPoE'
                            ELSE 'Hotspot'
                        END AS protocol,
                        ra.callingstationid AS device_mac,
                        split_part(CAST(ra.framedipaddress AS varchar), '/', 1) AS assigned_ip,
                        nd.name AS router_name,
                        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
                        nd.id AS router_device_id,
                        CASE WHEN ra.acctoutputoctets IS NULL THEN NULL
                             ELSE %1$s END AS download_bytes,
                        CASE WHEN ra.acctinputoctets IS NULL THEN NULL
                             ELSE %2$s END AS upload_bytes,
                        ra.acctstarttime AS connected_at,
                        'R' || ra.radacctid AS session_key,
                        ps.expiry_date AS expiry_date,
                        CAST(NULL AS timestamp) AS expires_at,
                        CAST(NULL AS bigint) AS session_id,
                        c.phone_number AS phone,
                        CAST(NULL AS varchar) AS package_name,
                        CAST(NULL AS varchar) AS voucher_code,
                        CAST(NULL AS varchar) AS mpesa_receipt,
                        CAST(NULL AS varchar) AS amount_paid,
                        split_part(CAST(ra.nasipaddress AS varchar), '/', 1) AS nas_ip,
                        -- Online only while the router keeps reporting: open rows that missed
                        -- %5$s interim updates lost their router/CPE without a Stop ("lost contact").
                        (COALESCE(ra.acctupdatetime, ra.acctstarttime)
                            > LOCALTIMESTAMP - MAKE_INTERVAL(secs => %5$s * COALESCE(NULLIF(
                                CASE WHEN COALESCE(ra.acctinterval, 0) <= 0 THEN NULL ELSE ra.acctinterval END,
                                0), 300))) AS online,
                        COALESCE(ra.acctupdatetime, ra.acctstarttime) AS last_seen,
                        CAST(NULL AS timestamp) AS offline_since
                    FROM radacct ra
                    LEFT JOIN pppoe_accounts pa ON pa.username = ra.username
                    LEFT JOIN users u ON u.idxno = pa.customer_idxno
                    LEFT JOIN customers c ON c.customer_id = pa.customer_id
                    LEFT JOIN pppoe_subscriptions ps
                           ON ps.account_id = pa.id
                          AND ps.id = (
                              SELECT ps2.id
                              FROM pppoe_subscriptions ps2
                              WHERE ps2.account_id = pa.id
                                AND ps2.status = 'ACTIVE'
                              ORDER BY ps2.expiry_date DESC, ps2.created_at DESC
                              LIMIT 1
                          )
                    -- The router: the account's own device when it has one, else the device whose
                    -- tunnel or LAN address is the NAS address (lowest id on a tie). Plain joins: the
                    -- earlier per-row lateral with an OR over three columns could not use an index and
                    -- scanned network_device once per open session (18.7 million scans by 17 Oct).
                    LEFT JOIN network_device nd_acc ON nd_acc.id = pa.network_device_id
                    LEFT JOIN (
                        SELECT DISTINCT ON (ip) ip, id AS device_id
                        FROM (SELECT vpn_ip AS ip, id FROM network_device WHERE vpn_ip IS NOT NULL
                              UNION ALL
                              SELECT ip_address, id FROM network_device WHERE ip_address IS NOT NULL) by_ip
                        ORDER BY ip, id
                    ) nas ON nas.ip = split_part(CAST(ra.nasipaddress AS varchar), '/', 1)
                    LEFT JOIN network_device nd ON nd.id = COALESCE(nd_acc.id, nas.device_id)
                    LEFT JOIN LATERAL (
                        SELECT cd.idxno, cd.package_id
                        FROM customer_devices cd
                        JOIN net_packages tvp
                          ON tvp.idxno = cd.package_id
                         -- a TV package by its service type, or (older rows) by the category
                         AND (UPPER(COALESCE(tvp.service_type, '')) = 'TV'
                              OR UPPER(COALESCE(tvp.package_category, '')) = 'TV')
                        WHERE LOWER(cd.mac_address) = LOWER(ra.callingstationid)
                          AND UPPER(COALESCE(cd.service_type, '')) = 'TV'
                        ORDER BY cd.idxno DESC
                        LIMIT 1
                    ) tvd ON true
                    WHERE ra.acctstoptime IS NULL
                      -- An open row the router stopped reporting, with no account behind it, is a
                      -- leftover of a session that ended without a Stop, not a customer: show such
                      -- a row only while it is online. PPPoE and TV rows keep "lost contact".
                      AND (pa.id IS NOT NULL OR tvd.idxno IS NOT NULL
                           OR COALESCE(ra.acctupdatetime, ra.acctstarttime)
                               > LOCALTIMESTAMP - MAKE_INTERVAL(secs => %5$s * COALESCE(NULLIF(
                                   CASE WHEN COALESCE(ra.acctinterval, 0) <= 0 THEN NULL ELSE ra.acctinterval END,
                                   0), 300)))
                      -- One probe per key instead of one OR (NOT EXISTS (a OR b OR c) is the same as
                      -- three NOT EXISTS): each can use an index, where the OR scanned hotspot_session
                      -- once per open radacct row.
                      AND NOT EXISTS (
                          SELECT 1 FROM hotspot_session hx
                          WHERE hx.voucher_code = ra.username
                            AND hx.session_status IN ('ACTIVE', 'DISCONNECTED')
                            AND hx.redeemed_at IS NOT NULL
                            AND (hx.expires_at IS NULL OR hx.expires_at > LOCALTIMESTAMP)
                      )
                      AND NOT EXISTS (
                          SELECT 1 FROM hotspot_session hx
                          WHERE UPPER(hx.mac_address) = UPPER(ra.username)
                            AND hx.session_status IN ('ACTIVE', 'DISCONNECTED')
                            AND hx.redeemed_at IS NOT NULL
                            AND (hx.expires_at IS NULL OR hx.expires_at > LOCALTIMESTAMP)
                      )
                      AND NOT EXISTS (
                          SELECT 1 FROM hotspot_session hx
                          WHERE UPPER(hx.mac_address) = UPPER(ra.callingstationid)
                            AND hx.session_status IN ('ACTIVE', 'DISCONNECTED')
                            AND hx.redeemed_at IS NOT NULL
                            AND (hx.expires_at IS NULL OR hx.expires_at > LOCALTIMESTAMP)
                      )
                      AND (CAST(? AS varchar) IS NULL OR COALESCE(pa.company_id, nd.company_id) = CAST(? AS varchar))
                      AND (CAST(? AS varchar) IS NULL OR COALESCE(CAST(pa.station_id AS varchar), nd.station_id) = CAST(? AS varchar))

                    UNION ALL

                    SELECT
                        COALESCE(hs.voucher_code, hs.client_phone, CAST(hs.id AS varchar)) AS subscriber_code,
                        COALESCE(c.full_name, hs.payer_phone, hs.client_phone, hs.mac_address) AS subscriber_name,
                        'Hotspot' AS protocol,
                        hs.mac_address AS device_mac,
                        COALESCE(ra.assigned_ip, hs.ip_address) AS assigned_ip,
                        nd.name AS router_name,
                        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
                        nd.id AS router_device_id,
                        CASE WHEN ra.acctstarttime IS NOT NULL THEN ra.download_bytes
                             WHEN hs_acct.never_reported THEN NULL
                             ELSE hs.data_downloaded_bytes END AS download_bytes,
                        CASE WHEN ra.acctstarttime IS NOT NULL THEN ra.upload_bytes
                             WHEN hs_acct.never_reported THEN NULL
                             ELSE hs.data_uploaded_bytes END AS upload_bytes,
                        COALESCE(ra.acctstarttime, hs.started_at) AS connected_at,
                        'H' || hs.id AS session_key,
                        CAST(NULL AS date) AS expiry_date,
                        hs.expires_at AS expires_at,
                        hs.id AS session_id,
                        COALESCE(hs.payer_phone, hs.client_phone) AS phone,
                        hs.package_name AS package_name,
                        hs.voucher_code AS voucher_code,
                        hs.mpesa_reference AS mpesa_receipt,
                        CAST(hs.amount_paid AS varchar) AS amount_paid,
                        ra.nas_ip AS nas_ip,
                        -- No open accounting row -> last_seen NULL -> "paid, not connected";
                        -- an open row the router stopped reporting -> "lost contact".
                        COALESCE(ra.last_seen > LOCALTIMESTAMP - MAKE_INTERVAL(secs => %5$s * ra.interval_secs), FALSE) AS online,
                        ra.last_seen AS last_seen,
                        -- Not reporting now, but the router did report this purchase and then a
                        -- stop: the customer went offline and can come back. Shown as "offline".
                        CASE WHEN ra.acctstarttime IS NULL THEN gone.stopped_at END AS offline_since
                    FROM hotspot_session hs
                    LEFT JOIN network_device nd ON nd.id = hs.device_id
                    LEFT JOIN LATERAL (
                        SELECT r.acctstarttime,
                               COALESCE(r.acctupdatetime, r.acctstarttime) AS last_seen,
                               CASE WHEN COALESCE(r.acctinterval, 0) <= 0 THEN 300 ELSE r.acctinterval END AS interval_secs,
                               split_part(CAST(r.framedipaddress AS varchar), '/', 1) AS assigned_ip,
                               split_part(CAST(r.nasipaddress AS varchar), '/', 1) AS nas_ip,
                               CASE WHEN r.acctoutputoctets IS NULL THEN NULL ELSE %3$s END AS download_bytes,
                               CASE WHEN r.acctinputoctets IS NULL THEN NULL ELSE %4$s END AS upload_bytes
                        FROM radacct r
                        WHERE r.acctstoptime IS NULL
                          AND (r.username = hs.voucher_code
                               OR UPPER(r.username) = UPPER(hs.mac_address)
                               OR UPPER(r.callingstationid) = UPPER(hs.mac_address))
                        ORDER BY COALESCE(r.acctupdatetime, r.acctstarttime) DESC
                        LIMIT 1
                    ) ra ON TRUE
                    LEFT JOIN LATERAL (
                        SELECT MAX(r2.acctstoptime) AS stopped_at
                        FROM radacct r2
                        WHERE r2.acctstoptime IS NOT NULL
                          AND r2.acctstarttime >= hs.started_at - INTERVAL '2 minutes'
                          AND (r2.username = hs.voucher_code OR r2.username = UPPER(hs.mac_address))
                    ) gone ON TRUE
                    CROSS JOIN LATERAL (
                        SELECT COALESCE(hs.data_downloaded_bytes, 0) = 0
                               AND COALESCE(hs.data_uploaded_bytes, 0) = 0
                               -- Two equality probes (each can use a radacct username index) instead of an
                               -- OR over UPPER(username). HotspotRadiusService writes MAC usernames upper-case.
                               AND NOT EXISTS (SELECT 1 FROM radacct ra_hs WHERE ra_hs.username = hs.voucher_code)
                               AND NOT EXISTS (SELECT 1 FROM radacct ra_hm WHERE ra_hm.username = UPPER(hs.mac_address))
                               -- Must cover callingstationid too: the lateral join above matches on it, so
                               -- omitting it here made the byte-fallback decision on a different key set.
                               AND NOT EXISTS (SELECT 1 FROM radacct ra_hc WHERE UPPER(ra_hc.callingstationid) = UPPER(hs.mac_address))
                               AS never_reported
                    ) hs_acct
                    -- Same-company customer only. Customers store 07XXXXXXXX, payments
                    -- 2547XXXXXXXX, so phones are matched on their last 9 digits.
                    LEFT JOIN LATERAL (
                        SELECT c0.full_name
                        FROM customers c0
                        WHERE RIGHT(REGEXP_REPLACE(c0.phone_number, '[^0-9]', '', 'g'), 9)
                              = RIGHT(REGEXP_REPLACE(COALESCE(hs.payer_phone, hs.client_phone), '[^0-9]', '', 'g'), 9)
                          AND c0.company_id IS NOT DISTINCT FROM hs.company_id
                        ORDER BY c0.full_name
                        LIMIT 1
                    ) c ON true
                    -- A router stop marks the session DISCONNECTED although the package is still
                    -- valid; it is kept while its RADIUS login still exists, which is what lets the
                    -- customer back in. A session staff disconnected has no login left and is not.
                    WHERE (hs.session_status = 'ACTIVE'
                           OR (hs.session_status = 'DISCONNECTED'
                               AND EXISTS (SELECT 1 FROM radcheck rc WHERE rc.username = hs.voucher_code)))
                      AND hs.redeemed_at IS NOT NULL
                      AND (hs.expires_at IS NULL OR hs.expires_at > LOCALTIMESTAMP)
                      AND (CAST(? AS varchar) IS NULL OR COALESCE(hs.company_id, nd.company_id) = CAST(? AS varchar))
                      AND (CAST(? AS varchar) IS NULL OR COALESCE(hs.station_id, nd.station_id) = CAST(? AS varchar))
                ) live
                """.formatted(RadacctByteMath.OUTPUT_TOTAL_PG.replace("acct", "ra.acct"),
                RadacctByteMath.INPUT_TOTAL_PG.replace("acct", "ra.acct"),
                RadacctByteMath.OUTPUT_TOTAL_PG.replace("acct", "r.acct"),
                RadacctByteMath.INPUT_TOTAL_PG.replace("acct", "r.acct"),
                STALE_AFTER_MISSED_INTERIMS);
    }

    private static LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp != null ? timestamp.toLocalDateTime() : null;
    }

    private static LocalDate toLocalDate(Date date) {
        return date != null ? date.toLocalDate() : null;
    }
}
