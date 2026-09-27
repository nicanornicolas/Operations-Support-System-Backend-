package com.ikonex.ibs_api.session.repository;

import com.ikonex.ibs_api.radius.RadacctByteMath;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Live session reads over RADIUS accounting (PPPoE, TV MAB) and hotspot sessions.
 * <p>
 * Every nullable filter is bound as {@code CAST(? AS varchar)}. A bare
 * {@code ? IS NULL} leaves PostgreSQL unable to infer the parameter type when the
 * JDBC driver sends an untyped null, which fails the whole statement with
 * "could not determine data type of parameter $1": that was the HTTP 500 on
 * {@code GET /api/v1/sessions/live} for every request without a companyId.
 */
@Repository
@RequiredArgsConstructor
public class JdbcLiveSessionRepository implements LiveSessionRepository {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<LiveSessionRow> findLiveSessions(Pageable pageable, String companyId, String stationId) {
        return jdbcTemplate.query(liveSessionsSql() + " ORDER BY connected_at DESC NULLS LAST, session_key ASC LIMIT ? OFFSET ?",
                (rs, rowNum) -> new LiveSessionRow(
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
                        toLocalDateTime(rs.getTimestamp("expires_at"))
                ),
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
        String sql = """
                SELECT
                    COUNT(*) AS currently_connected,
                    COUNT(*) FILTER (WHERE protocol = 'PPPoE') AS pppoe_count,
                    COUNT(*) FILTER (WHERE protocol = 'Hotspot') AS hotspot_count,
                    COUNT(*) FILTER (WHERE protocol = 'TV_MAB') AS tv_count,
                    COUNT(*) FILTER (WHERE download_bytes IS NULL OR upload_bytes IS NULL) AS without_counters,
                    COALESCE(SUM(download_bytes), 0) AS download_bytes_total,
                    COALESCE(SUM(upload_bytes), 0) AS upload_bytes_total,
                    COALESCE(SUM(download_bytes), 0) + COALESCE(SUM(upload_bytes), 0) AS total_bytes_total
                FROM (
                %s
                ) live
                """.formatted(liveSessionsSql());
        return jdbcTemplate.queryForObject(sql,
                (rs, rowNum) -> new LiveSessionKpiRow(
                        rs.getLong("currently_connected"),
                        rs.getLong("pppoe_count"),
                        rs.getLong("hotspot_count"),
                        rs.getLong("tv_count"),
                        rs.getLong("without_counters"),
                        rs.getString("download_bytes_total"),
                        rs.getString("upload_bytes_total"),
                        rs.getString("total_bytes_total")
                ),
                scopeArgs(companyId, stationId));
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
     * Byte counters are NULL (not 0) when the source has never reported them: a
     * RADIUS Start record before its first Interim-Update, or a hotspot session
     * with no accounting yet. hotspot_session byte columns are NOT NULL DEFAULT 0,
     * so for hotspot "never reported" means both counters are 0 and no RADIUS
     * accounting row exists for the voucher code or MAC. RADIUS values are 64-bit,
     * rollover-corrected ({@code gigawords * 2^32 + octets}).
     * <p>
     * Hotspot clients are also RADIUS users (username = voucher code or MAC), so
     * their accounting rows appear in radacct as well. Those rows are excluded
     * from the RADIUS branch and reported once, from hotspot_session.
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
                            ELSE 'PPPoE'
                        END AS protocol,
                        ra.callingstationid AS device_mac,
                        split_part(CAST(ra.framedipaddress AS varchar), '/', 1) AS assigned_ip,
                        nd.name AS router_name,
                        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
                        CASE WHEN ra.acctoutputoctets IS NULL THEN NULL
                             ELSE %s END AS download_bytes,
                        CASE WHEN ra.acctinputoctets IS NULL THEN NULL
                             ELSE %s END AS upload_bytes,
                        ra.acctstarttime AS connected_at,
                        'R' || ra.radacctid AS session_key,
                        ps.expiry_date AS expiry_date,
                        CAST(NULL AS timestamp) AS expires_at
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
                    LEFT JOIN LATERAL (
                        SELECT nd0.*
                        FROM network_device nd0
                        WHERE nd0.id = pa.network_device_id
                           OR split_part(CAST(ra.nasipaddress AS varchar), '/', 1) = nd0.vpn_ip
                           OR split_part(CAST(ra.nasipaddress AS varchar), '/', 1) = nd0.ip_address
                        ORDER BY CASE WHEN nd0.id = pa.network_device_id THEN 0 ELSE 1 END, nd0.id
                        LIMIT 1
                    ) nd ON true
                    LEFT JOIN LATERAL (
                        SELECT cd.idxno, cd.package_id
                        FROM customer_devices cd
                        JOIN net_packages tvp
                          ON tvp.idxno = cd.package_id
                         AND UPPER(COALESCE(tvp.package_category, '')) = 'TV'
                        WHERE LOWER(cd.mac_address) = LOWER(ra.callingstationid)
                          AND UPPER(COALESCE(cd.service_type, '')) = 'TV'
                        ORDER BY cd.idxno DESC
                        LIMIT 1
                    ) tvd ON true
                    WHERE ra.acctstoptime IS NULL
                      AND NOT EXISTS (
                          SELECT 1
                          FROM hotspot_session hs_dup
                          WHERE hs_dup.session_status = 'ACTIVE'
                            AND (hs_dup.voucher_code = ra.username
                                 OR UPPER(hs_dup.mac_address) = ra.username)
                      )
                      AND (CAST(? AS varchar) IS NULL OR COALESCE(pa.company_id, nd.company_id) = CAST(? AS varchar))
                      AND (CAST(? AS varchar) IS NULL OR COALESCE(CAST(pa.station_id AS varchar), nd.station_id) = CAST(? AS varchar))

                    UNION ALL

                    SELECT
                        COALESCE(hs.voucher_code, hs.client_phone, CAST(hs.id AS varchar)) AS subscriber_code,
                        COALESCE(c.full_name, hs.client_phone, hs.payer_phone, hs.mac_address) AS subscriber_name,
                        'Hotspot' AS protocol,
                        hs.mac_address AS device_mac,
                        hs.ip_address AS assigned_ip,
                        nd.name AS router_name,
                        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
                        CASE WHEN hs_acct.never_reported THEN NULL ELSE hs.data_downloaded_bytes END AS download_bytes,
                        CASE WHEN hs_acct.never_reported THEN NULL ELSE hs.data_uploaded_bytes END AS upload_bytes,
                        hs.started_at AS connected_at,
                        'H' || hs.id AS session_key,
                        CAST(NULL AS date) AS expiry_date,
                        hs.expires_at AS expires_at
                    FROM hotspot_session hs
                    LEFT JOIN network_device nd ON nd.id = hs.device_id
                    CROSS JOIN LATERAL (
                        SELECT COALESCE(hs.data_downloaded_bytes, 0) = 0
                               AND COALESCE(hs.data_uploaded_bytes, 0) = 0
                               -- Two equality probes (each can use a radacct username index) instead of an
                               -- OR over UPPER(username), which forced a scan of all of radacct per session.
                               -- HotspotRadiusService writes MAC usernames upper-case.
                               AND NOT EXISTS (SELECT 1 FROM radacct ra_hs WHERE ra_hs.username = hs.voucher_code)
                               AND NOT EXISTS (SELECT 1 FROM radacct ra_hm WHERE ra_hm.username = UPPER(hs.mac_address))
                               AS never_reported
                    ) hs_acct
                    LEFT JOIN LATERAL (
                        SELECT c0.full_name
                        FROM customers c0
                        WHERE c0.phone_number = hs.client_phone
                          AND c0.company_id IS NOT DISTINCT FROM hs.company_id
                        ORDER BY c0.full_name
                        LIMIT 1
                    ) c ON true
                    WHERE hs.session_status = 'ACTIVE'
                      AND (CAST(? AS varchar) IS NULL OR COALESCE(hs.company_id, nd.company_id) = CAST(? AS varchar))
                      AND (CAST(? AS varchar) IS NULL OR COALESCE(hs.station_id, nd.station_id) = CAST(? AS varchar))
                ) live
                """.formatted(RadacctByteMath.OUTPUT_TOTAL_PG.replace("acct", "ra.acct"),
                RadacctByteMath.INPUT_TOTAL_PG.replace("acct", "ra.acct"));
    }

    private static LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp != null ? timestamp.toLocalDateTime() : null;
    }

    private static LocalDate toLocalDate(Date date) {
        return date != null ? date.toLocalDate() : null;
    }
}
