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

/**
 * Subscriber hub reads.
 * <p>
 * Lifecycle status is derived in SQL (same rules as
 * {@code SubscriberHubStatusUtil.deriveStatus}) so the status filter, the page, the
 * total and the KPIs are all computed over the same row set. It used to be derived
 * in Java after LIMIT/OFFSET, so filtering emptied pages while totalElements still
 * counted unfiltered rows, and the KPIs described only the current page.
 * <p>
 * Every filter goes through one {@code params} CTE with typed casts; a bare
 * {@code ? IS NULL} with a null argument fails on PostgreSQL ("could not determine
 * data type of parameter").
 */
@Repository
@RequiredArgsConstructor
public class JdbcSubscriberHubRepository implements SubscriberHubRepository {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<SubscriberHubRawRow> findRows(Pageable pageable, String statusFilter, String companyId,
                                              String search, LocalDate today) {
        return jdbcTemplate.query(hubSql() + """
                        SELECT * FROM hub
                        WHERE (CAST(? AS varchar) IS NULL OR status = CAST(? AS varchar))
                        ORDER BY id DESC
                        LIMIT ? OFFSET ?
                        """,
                (rs, rowNum) -> new SubscriberHubRawRow(
                        rs.getLong("id"),
                        rs.getString("code"),
                        rs.getString("full_name"),
                        rs.getString("phone"),
                        rs.getString("email"),
                        toLocalDateTime(rs.getTimestamp("created_at")),
                        rs.getString("status"),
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
                        rs.getBoolean("is_online"),
                        rs.getString("active_session_id"),
                        toLocalDateTime(rs.getTimestamp("last_seen_at"))
                ),
                today, companyId, searchPattern(search),
                statusFilter, statusFilter,
                pageable.getPageSize(), pageable.getOffset());
    }

    @Override
    public long countRows(String statusFilter, String companyId, String search, LocalDate today) {
        Long count = jdbcTemplate.queryForObject(hubSql() + """
                        SELECT COUNT(*) FROM hub
                        WHERE (CAST(? AS varchar) IS NULL OR status = CAST(? AS varchar))
                        """,
                Long.class,
                today, companyId, searchPattern(search), statusFilter, statusFilter);
        return count != null ? count : 0L;
    }

    @Override
    public SubscriberHubKpiRow kpis(String companyId, String search, LocalDate today) {
        return jdbcTemplate.queryForObject(hubSql() + """
                        SELECT
                            COUNT(*) AS all_users,
                            COUNT(*) FILTER (WHERE is_online) AS online,
                            COUNT(*) FILTER (WHERE status = 'ACTIVE') AS active,
                            COUNT(*) FILTER (WHERE status = 'GRACE') AS grace,
                            COUNT(*) FILTER (WHERE status = 'EXPIRED') AS expired,
                            COUNT(*) FILTER (WHERE status = 'SUSPENDED') AS suspended,
                            COUNT(*) FILTER (WHERE expiry_date > (SELECT today FROM params)
                                               AND expiry_date <= (SELECT today FROM params) + 7) AS expiring_7d,
                            COUNT(*) FILTER (WHERE CAST(created_at AS date) BETWEEN (SELECT today FROM params) - 6
                                                                               AND (SELECT today FROM params)) AS new_this_week
                        FROM hub
                        """,
                (rs, rowNum) -> new SubscriberHubKpiRow(
                        rs.getLong("all_users"),
                        rs.getLong("online"),
                        rs.getLong("active"),
                        rs.getLong("grace"),
                        rs.getLong("expired"),
                        rs.getLong("suspended"),
                        rs.getLong("expiring_7d"),
                        rs.getLong("new_this_week")
                ),
                today, companyId, searchPattern(search));
    }

    @Override
    public long countActiveSubscribers(String companyId, LocalDate today) {
        String sql = """
                SELECT COUNT(*)
                  FROM pppoe_subscriptions ps
                  JOIN pppoe_accounts pa ON pa.id = ps.account_id
                 WHERE ps.status = 'ACTIVE'
                   AND COALESCE(ps.is_active, TRUE) = TRUE
                   AND (CAST(? AS varchar) IS NULL OR pa.company_id = CAST(? AS varchar))
                """;
        Long count = jdbcTemplate.queryForObject(sql, Long.class, companyId, companyId);
        return count != null ? count : 0L;
    }

    /**
     * WITH params, hub AS (...). Binds, in order: today (date), companyId, search pattern.
     * <p>
     * Subscribers are customer accounts: role 05/CUSTOMER, or any user that owns a
     * PPPoE account. Staff and investor logins in the same users table are excluded.
     */
    static String hubSql() {
        return """
                WITH params AS (
                    SELECT CAST(? AS date) AS today,
                           CAST(? AS varchar) AS company_id,
                           CAST(? AS varchar) AS pattern
                ),
                base AS (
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
                        active_ra.framedipaddress AS ip_address,
                        active_ra.acctsessionid AS radius_session_id,
                        primary_device.service_type AS device_type,
                        primary_device.mac_address AS mac_address,
                        primary_device.service_type AS customer_device_service_type,
                        CASE WHEN UPPER(COALESCE(tv_pkg.service_type, '')) = 'TV' THEN 'TV'
                             ELSE tv_pkg.package_category END AS tv_package_category,
                        latest_hotspot.id AS hotspot_id,
                        latest_hotspot.session_status AS hotspot_session_status,
                        COALESCE(unpaid.balance, 0) AS unpaid_balance,
                        GREATEST(last_ra.seen_at, latest_hotspot.seen_at) AS last_seen_at
                    FROM users u
                    CROSS JOIN params p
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
                        SELECT split_part(CAST(ra.framedipaddress AS varchar), '/', 1) AS framedipaddress,
                               ra.acctsessionid
                        FROM radacct ra
                        WHERE ra.username IN (u.username, pa.username)
                          AND ra.acctstoptime IS NULL
                        ORDER BY ra.acctstarttime DESC NULLS LAST
                        LIMIT 1
                    ) active_ra ON true
                    LEFT JOIN LATERAL (
                        SELECT MAX(GREATEST(ra.acctstarttime, ra.acctupdatetime, ra.acctstoptime)) AS seen_at
                        FROM radacct ra
                        WHERE ra.username IN (u.username, pa.username)
                    ) last_ra ON true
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
                        SELECT hs.id, hs.session_status,
                               GREATEST(hs.started_at, hs.ended_at) AS seen_at
                        FROM hotspot_session hs
                        WHERE hs.client_phone = u.phone_number
                          AND hs.company_id IS NOT DISTINCT FROM u.company_id
                        ORDER BY hs.created_at DESC
                        LIMIT 1
                    ) latest_hotspot ON true
                    LEFT JOIN LATERAL (
                        SELECT SUM(i.amount) AS balance
                        FROM invoices i
                        WHERE i.customer_idxno = u.idxno
                          AND UPPER(i.status) = 'UNPAID'
                    ) unpaid ON true
                    WHERE u.deleted_at IS NULL
                      AND (UPPER(COALESCE(u.role, '')) = '05' OR pa.id IS NOT NULL)
                      AND (p.company_id IS NULL OR u.company_id = p.company_id)
                      AND (p.pattern IS NULL OR u.full_name ILIKE p.pattern OR u.username ILIKE p.pattern
                           OR u.phone_number ILIKE p.pattern)
                ),
                hub AS (
                    SELECT b.*,
                           CASE
                               WHEN b.user_active = FALSE
                                    OR UPPER(COALESCE(b.account_status, '')) = 'SUSPENDED'
                                    OR UPPER(COALESCE(b.subscription_status, '')) = 'SUSPENDED' THEN 'SUSPENDED'
                               WHEN b.expiry_date IS NULL THEN
                                   CASE WHEN UPPER(COALESCE(b.subscription_status, '')) = 'ACTIVE'
                                          OR UPPER(COALESCE(b.account_status, '')) = 'ACTIVE'
                                        THEN 'ACTIVE' ELSE 'EXPIRED' END
                               WHEN b.expiry_date < (SELECT today FROM params) THEN
                                   CASE WHEN (SELECT today FROM params) - b.expiry_date < 3 AND b.unpaid_balance > 0
                                        THEN 'GRACE' ELSE 'EXPIRED' END
                               ELSE 'ACTIVE'
                           END AS status,
                           (b.radius_session_id IS NOT NULL
                            OR UPPER(COALESCE(b.hotspot_session_status, '')) = 'ACTIVE') AS is_online,
                           COALESCE(b.radius_session_id,
                                    CASE WHEN UPPER(COALESCE(b.hotspot_session_status, '')) = 'ACTIVE'
                                         THEN 'HS-' || b.hotspot_id END) AS active_session_id
                    FROM base b
                )
                """;
    }

    private static String searchPattern(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }
        // Escape LIKE wildcards so a search for "50%" matches the literal text.
        String escaped = search.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    private static LocalDate toLocalDate(Date date) {
        return date != null ? date.toLocalDate() : null;
    }

    private static LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp != null ? timestamp.toLocalDateTime() : null;
    }
}
