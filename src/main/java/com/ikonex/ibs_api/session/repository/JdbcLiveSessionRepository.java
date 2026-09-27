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

    @Override
    public List<LiveSessionRow> findLiveSessions(Pageable pageable, String companyId, String stationId) {
        return jdbcTemplate.query(liveSessionsSql() + " ORDER BY online DESC, connected_at DESC LIMIT ? OFFSET ?",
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
                        toLocalDateTime(rs.getTimestamp("expires_at")),
                        rs.getObject("session_id") != null ? rs.getLong("session_id") : null,
                        rs.getString("phone"),
                        rs.getString("package_name"),
                        rs.getString("voucher_code"),
                        rs.getString("mpesa_receipt"),
                        rs.getString("amount_paid"),
                        rs.getString("nas_ip"),
                        rs.getBoolean("online"),
                        toLocalDateTime(rs.getTimestamp("last_seen"))
                ),
                companyId, companyId, stationId, stationId,
                companyId, companyId, stationId, stationId,
                pageable.getPageSize(), pageable.getOffset());
    }

    @Override
    public long countLiveSessions(String companyId, String stationId) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM (" + liveSessionsSql() + ") live",
                Long.class,
                companyId, companyId, stationId, stationId,
                companyId, companyId, stationId, stationId);
        return count != null ? count : 0L;
    }

    @Override
    public LiveSessionKpiRow getLiveSessionKpis(String companyId, String stationId) {
        String sql = """
                SELECT
                    COUNT(*) FILTER (WHERE online) AS currently_connected,
                    COUNT(*) FILTER (WHERE online AND protocol = 'PPPoE') AS pppoe_count,
                    COUNT(*) FILTER (WHERE online AND protocol = 'Hotspot') AS hotspot_count,
                    COUNT(*) FILTER (WHERE NOT online AND last_seen IS NULL) AS paid_not_connected,
                    COUNT(*) FILTER (WHERE NOT online AND last_seen IS NOT NULL) AS lost_contact,
                    COALESCE(SUM(download_bytes), 0) AS download_bytes_total,
                    COALESCE(SUM(upload_bytes), 0) AS upload_bytes_total,
                    COALESCE(SUM(download_bytes + upload_bytes), 0) AS total_bytes_total
                FROM (
                %s
                ) live
                """.formatted(liveSessionsSql());
        return jdbcTemplate.queryForObject(sql,
                (rs, rowNum) -> new LiveSessionKpiRow(
                        rs.getLong("currently_connected"),
                        rs.getLong("pppoe_count"),
                        rs.getLong("hotspot_count"),
                        rs.getLong("paid_not_connected"),
                        rs.getLong("lost_contact"),
                        rs.getString("download_bytes_total"),
                        rs.getString("upload_bytes_total"),
                        rs.getString("total_bytes_total")
                ),
                companyId, companyId, stationId, stationId,
                companyId, companyId, stationId, stationId);
    }

    /**
     * PPPoE / TV sessions come from open radacct rows. Hotspot sessions come from
     * redeemed, unexpired hotspot_session rows (the paid entitlement) joined to their
     * open radacct row, if any: online = the router is accounting traffic for it now.
     * Open radacct rows that belong to a hotspot session are excluded from the first
     * branch so a hotspot user is never listed twice; radacct rows that match no
     * account at all stay visible as unlinked Hotspot rows.
     */
    private String liveSessionsSql() {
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
                        SPLIT_PART(CAST(ra.framedipaddress AS text), '/', 1) AS assigned_ip,
                        nd.name AS router_name,
                        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
                        %1$s AS download_bytes,
                        %2$s AS upload_bytes,
                        ra.acctstarttime AS connected_at,
                        ps.expiry_date AS expiry_date,
                        NULL AS expires_at,
                        CAST(NULL AS bigint) AS session_id,
                        c.phone_number AS phone,
                        CAST(NULL AS varchar) AS package_name,
                        CAST(NULL AS varchar) AS voucher_code,
                        CAST(NULL AS varchar) AS mpesa_receipt,
                        CAST(NULL AS varchar) AS amount_paid,
                        SPLIT_PART(CAST(ra.nasipaddress AS text), '/', 1) AS nas_ip,
                        (COALESCE(ra.acctupdatetime, ra.acctstarttime)
                            > LOCALTIMESTAMP - MAKE_INTERVAL(secs => %5$s * COALESCE(NULLIF(ra.acctinterval, 0), 300))) AS online,
                        COALESCE(ra.acctupdatetime, ra.acctstarttime) AS last_seen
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
                    LEFT JOIN network_device nd
                           ON nd.id = pa.network_device_id
                           OR SPLIT_PART(CAST(ra.nasipaddress AS text), '/', 1) = nd.vpn_ip
                           OR SPLIT_PART(CAST(ra.nasipaddress AS text), '/', 1) = nd.ip_address
                    LEFT JOIN customer_devices tvd
                           ON LOWER(tvd.mac_address) = LOWER(ra.callingstationid)
                          AND UPPER(COALESCE(tvd.service_type, '')) = 'TV'
                    LEFT JOIN net_packages tvp
                           ON tvp.idxno = tvd.package_id
                          AND UPPER(COALESCE(tvp.package_category, '')) = 'TV'
                    WHERE ra.acctstoptime IS NULL
                      AND (?::text IS NULL OR COALESCE(pa.company_id, nd.company_id) = ?::text)
                      AND (?::text IS NULL OR COALESCE(CAST(pa.station_id AS varchar), nd.station_id) = ?::text)
                      AND (tvd.idxno IS NULL OR tvp.idxno IS NOT NULL)
                      AND NOT EXISTS (
                          SELECT 1 FROM hotspot_session hx
                          WHERE hx.session_status = 'ACTIVE'
                            AND hx.redeemed_at IS NOT NULL
                            AND (hx.voucher_code = ra.username
                                 OR UPPER(hx.mac_address) = UPPER(ra.username)
                                 OR UPPER(hx.mac_address) = UPPER(ra.callingstationid))
                      )

                    UNION ALL

                    SELECT
                        COALESCE(hs.voucher_code, hs.client_phone, CAST(hs.id AS varchar)) AS subscriber_code,
                        COALESCE(c.full_name, hs.payer_phone, hs.client_phone, hs.mac_address) AS subscriber_name,
                        'Hotspot' AS protocol,
                        hs.mac_address AS device_mac,
                        COALESCE(ra.assigned_ip, hs.ip_address) AS assigned_ip,
                        nd.name AS router_name,
                        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
                        COALESCE(ra.download_bytes, hs.data_downloaded_bytes, 0) AS download_bytes,
                        COALESCE(ra.upload_bytes, hs.data_uploaded_bytes, 0) AS upload_bytes,
                        COALESCE(ra.acctstarttime, hs.started_at) AS connected_at,
                        NULL AS expiry_date,
                        hs.expires_at AS expires_at,
                        hs.id AS session_id,
                        COALESCE(hs.payer_phone, hs.client_phone) AS phone,
                        hs.package_name AS package_name,
                        hs.voucher_code AS voucher_code,
                        hs.mpesa_reference AS mpesa_receipt,
                        CAST(hs.amount_paid AS varchar) AS amount_paid,
                        ra.nas_ip AS nas_ip,
                        (ra.last_seen > LOCALTIMESTAMP - MAKE_INTERVAL(secs => %5$s * ra.interval_secs)) AS online,
                        ra.last_seen AS last_seen
                    FROM hotspot_session hs
                    LEFT JOIN network_device nd ON nd.id = hs.device_id
                    -- Customers store 07XXXXXXXX, payments 2547XXXXXXXX: match on the last 9 digits.
                    LEFT JOIN LATERAL (
                        SELECT cx.full_name
                        FROM customers cx
                        WHERE RIGHT(REGEXP_REPLACE(cx.phone_number, '[^0-9]', '', 'g'), 9)
                              = RIGHT(REGEXP_REPLACE(COALESCE(hs.payer_phone, hs.client_phone), '[^0-9]', '', 'g'), 9)
                        LIMIT 1
                    ) c ON TRUE
                    LEFT JOIN LATERAL (
                        SELECT r.acctstarttime,
                               COALESCE(r.acctupdatetime, r.acctstarttime) AS last_seen,
                               COALESCE(NULLIF(r.acctinterval, 0), 300) AS interval_secs,
                               SPLIT_PART(CAST(r.framedipaddress AS text), '/', 1) AS assigned_ip,
                               SPLIT_PART(CAST(r.nasipaddress AS text), '/', 1) AS nas_ip,
                               %3$s AS download_bytes,
                               %4$s AS upload_bytes
                        FROM radacct r
                        WHERE r.acctstoptime IS NULL
                          AND (r.username = hs.voucher_code
                               OR UPPER(r.username) = UPPER(hs.mac_address)
                               OR UPPER(r.callingstationid) = UPPER(hs.mac_address))
                        ORDER BY COALESCE(r.acctupdatetime, r.acctstarttime) DESC
                        LIMIT 1
                    ) ra ON TRUE
                    WHERE hs.session_status = 'ACTIVE'
                      AND hs.redeemed_at IS NOT NULL
                      AND (hs.expires_at IS NULL OR hs.expires_at > LOCALTIMESTAMP)
                      AND (?::text IS NULL OR COALESCE(hs.company_id, nd.company_id) = ?::text)
                      AND (?::text IS NULL OR COALESCE(hs.station_id, nd.station_id) = ?::text)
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
