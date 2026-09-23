package com.ikonex.ibs_api.subscriber.repository;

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
public class JdbcSubscriberHubRepository implements SubscriberHubRepository {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<SubscriberHubRawRow> findRows(Pageable pageable, String statusFilter, String companyId, String search) {
        return jdbcTemplate.query(baseSql() + " ORDER BY u.idxno DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> new SubscriberHubRawRow(
                        rs.getLong("id"),
                        rs.getString("code"),
                        rs.getString("full_name"),
                        rs.getString("phone"),
                        rs.getString("email"),
                        toLocalDateTime(rs.getTimestamp("created_at")),
                        rs.getBoolean("user_active"),
                        rs.getString("account_status"),
                        rs.getString("subscription_status"),
                        toLocalDate(rs.getDate("expiry_date")),
                        rs.getString("pppoe_package_name"),
                        rs.getObject("download_speed") != null ? rs.getLong("download_speed") : null,
                        rs.getBigDecimal("pppoe_price"),
                        rs.getString("nas_name"),
                        rs.getString("ip_address"),
                        rs.getString("device_type"),
                        rs.getString("mac_address"),
                        rs.getString("customer_device_service_type"),
                        rs.getString("tv_package_category"),
                        rs.getString("hotspot_session_status"),
                        rs.getBigDecimal("unpaid_balance"),
                        toLocalDateTime(rs.getTimestamp("last_online_at"))
                ),
                companyId, companyId,
                searchPattern(search), searchPattern(search), searchPattern(search), searchPattern(search),
                pageable.getPageSize(), pageable.getOffset());
    }

    @Override
    public long countRows(String statusFilter, String companyId, String search) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM (" + baseSql() + ") rows",
                Long.class,
                companyId, companyId,
                searchPattern(search), searchPattern(search), searchPattern(search), searchPattern(search));
        return count != null ? count : 0L;
    }

    private String baseSql() {
        return """
                SELECT
                    u.idxno AS id,
                    u.username AS code,
                    u.full_name AS full_name,
                    u.phone_number AS phone,
                    u.email AS email,
                    u.created_at AS created_at,
                    u.isactive AS user_active,
                    pa.status AS account_status,
                    ps.status AS subscription_status,
                    ps.expiry_date AS expiry_date,
                    pp.name AS pppoe_package_name,
                    pp.download_speed AS download_speed,
                    pp.price AS pppoe_price,
                    nd.name AS nas_name,
                    COALESCE(active_ra.framedipaddress, NULL) AS ip_address,
                    primary_device.service_type AS device_type,
                    primary_device.mac_address AS mac_address,
                    primary_device.service_type AS customer_device_service_type,
                    tv_pkg.package_category AS tv_package_category,
                    latest_hotspot.session_status AS hotspot_session_status,
                    COALESCE(unpaid.balance, 0) AS unpaid_balance,
                    active_ra.last_online_at AS last_online_at
                FROM users u
                LEFT JOIN LATERAL (
                    SELECT *
                    FROM pppoe_accounts pa
                    WHERE pa.customer_idxno = u.idxno
                    ORDER BY pa.created_at DESC
                    LIMIT 1
                ) pa ON true
                LEFT JOIN LATERAL (
                    SELECT *
                    FROM pppoe_subscriptions ps
                    WHERE ps.account_id = pa.id
                    ORDER BY ps.expiry_date DESC, ps.created_at DESC
                    LIMIT 1
                ) ps ON true
                LEFT JOIN pppoe_packages pp ON pp.id = ps.package_id
                LEFT JOIN network_device nd ON nd.id = pa.network_device_id
                LEFT JOIN LATERAL (
                    SELECT CAST(ra.framedipaddress AS varchar) AS framedipaddress,
                           ra.acctstarttime AS last_online_at
                    FROM radacct ra
                    WHERE ra.username = u.username
                      AND ra.acctstoptime IS NULL
                    ORDER BY ra.acctstarttime DESC
                    LIMIT 1
                ) active_ra ON true
                LEFT JOIN LATERAL (
                    SELECT cd.*
                    FROM customer_devices cd
                    WHERE cd.customer_idxno = u.idxno
                    ORDER BY CASE WHEN UPPER(COALESCE(cd.service_type, '')) = 'TV' THEN 0 ELSE 1 END,
                             cd.updated_at DESC NULLS LAST,
                             cd.idxno DESC
                    LIMIT 1
                ) primary_device ON true
                LEFT JOIN net_packages tv_pkg ON tv_pkg.idxno = primary_device.package_id
                LEFT JOIN LATERAL (
                    SELECT hs.session_status
                    FROM hotspot_session hs
                    WHERE hs.client_phone = u.phone_number
                    ORDER BY hs.created_at DESC
                    LIMIT 1
                ) latest_hotspot ON true
                LEFT JOIN LATERAL (
                    SELECT SUM(i.amount) AS balance
                    FROM invoices i
                    WHERE i.customer_idxno = u.idxno
                      AND UPPER(i.status) = 'UNPAID'
                ) unpaid ON true
                WHERE (? IS NULL OR u.company_id = ?)
                  AND (? IS NULL OR u.full_name ILIKE ? OR u.username ILIKE ? OR u.phone_number ILIKE ?)
                """;
    }

    private static String searchPattern(String search) {
        return search == null || search.isBlank() ? null : "%" + search.trim() + "%";
    }

    private static LocalDate toLocalDate(Date date) {
        return date != null ? date.toLocalDate() : null;
    }

    private static LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp != null ? timestamp.toLocalDateTime() : null;
    }
}
