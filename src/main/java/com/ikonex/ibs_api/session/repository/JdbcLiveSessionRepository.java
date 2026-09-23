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

    @Override
    public List<LiveSessionRow> findLiveSessions(Pageable pageable, String companyId, String stationId) {
        return jdbcTemplate.query(liveSessionsSql() + " ORDER BY connected_at DESC LIMIT ? OFFSET ?",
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
                    COUNT(*) AS currently_connected,
                    COUNT(*) FILTER (WHERE protocol = 'PPPoE') AS pppoe_count,
                    COUNT(*) FILTER (WHERE protocol = 'Hotspot') AS hotspot_count,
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
                        rs.getString("download_bytes_total"),
                        rs.getString("upload_bytes_total"),
                        rs.getString("total_bytes_total")
                ),
                companyId, companyId, stationId, stationId,
                companyId, companyId, stationId, stationId);
    }

    private String liveSessionsSql() {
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
                        CAST(ra.framedipaddress AS varchar) AS assigned_ip,
                        nd.name AS router_name,
                        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
                        %s AS download_bytes,
                        %s AS upload_bytes,
                        ra.acctstarttime AS connected_at,
                        ps.expiry_date AS expiry_date,
                        NULL AS expires_at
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
                           OR CAST(ra.nasipaddress AS varchar) = nd.vpn_ip
                           OR CAST(ra.nasipaddress AS varchar) = nd.ip_address
                    LEFT JOIN customer_devices tvd
                           ON LOWER(tvd.mac_address) = LOWER(ra.callingstationid)
                          AND UPPER(COALESCE(tvd.service_type, '')) = 'TV'
                    LEFT JOIN net_packages tvp
                           ON tvp.idxno = tvd.package_id
                          AND UPPER(COALESCE(tvp.package_category, '')) = 'TV'
                    WHERE ra.acctstoptime IS NULL
                      AND (? IS NULL OR COALESCE(pa.company_id, nd.company_id) = ?)
                      AND (? IS NULL OR COALESCE(CAST(pa.station_id AS varchar), nd.station_id) = ?)
                      AND (tvd.idxno IS NULL OR tvp.idxno IS NOT NULL)

                    UNION ALL

                    SELECT
                        COALESCE(hs.voucher_code, hs.client_phone, CAST(hs.id AS varchar)) AS subscriber_code,
                        COALESCE(c.full_name, hs.client_phone, hs.payer_phone, hs.mac_address) AS subscriber_name,
                        'Hotspot' AS protocol,
                        hs.mac_address AS device_mac,
                        hs.ip_address AS assigned_ip,
                        nd.name AS router_name,
                        COALESCE(nd.vpn_ip, nd.ip_address) AS router_management_ip,
                        COALESCE(hs.data_downloaded_bytes, 0) AS download_bytes,
                        COALESCE(hs.data_uploaded_bytes, 0) AS upload_bytes,
                        hs.started_at AS connected_at,
                        NULL AS expiry_date,
                        hs.expires_at AS expires_at
                    FROM hotspot_session hs
                    LEFT JOIN network_device nd ON nd.id = hs.device_id
                    LEFT JOIN customers c ON c.phone_number = hs.client_phone
                    WHERE hs.session_status = 'ACTIVE'
                      AND (? IS NULL OR COALESCE(hs.company_id, nd.company_id) = ?)
                      AND (? IS NULL OR COALESCE(hs.station_id, nd.station_id) = ?)
                ) live
                """.formatted(RadacctByteMath.OUTPUT_TOTAL_PG, RadacctByteMath.INPUT_TOTAL_PG);
    }

    private static LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp != null ? timestamp.toLocalDateTime() : null;
    }

    private static LocalDate toLocalDate(Date date) {
        return date != null ? date.toLocalDate() : null;
    }
}
