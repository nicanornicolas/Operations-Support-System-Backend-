package com.ikonex.ibs_api.bulkalerts.ibs;

import com.ikonex.ibs_api.bulkalerts.core.spi.AlertAudienceProvider;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.time.LocalDate;
import java.util.*;

/**
 * IBS campaign audiences (the wizard's Audience step). Customers are IBS users
 * with role 05; every query is restricted to one company. Read-only.
 */
@Component
@RequiredArgsConstructor
public class IbsAudienceProvider implements AlertAudienceProvider {

    private static final List<AudienceDefinition> AUDIENCES = List.of(
            new AudienceDefinition("ALL_CUSTOMERS", "All customers", "Every active customer account", List.of()),
            new AudienceDefinition("ACTIVE", "Active subscribers", "Customers with a PPPoE subscription that has not expired", List.of()),
            new AudienceDefinition("EXPIRED", "Expired subscribers", "Customers whose PPPoE subscriptions have all expired", List.of()),
            new AudienceDefinition("EXPIRING_IN_DAYS", "Expiring soon", "Active subscriptions expiring within N days", List.of("days")),
            new AudienceDefinition("BY_STATION", "By station", "Customers at one station", List.of("stationId")),
            new AudienceDefinition("BY_PACKAGE", "By package", "Active subscribers on one PPPoE package", List.of("packageId")),
            new AudienceDefinition("HOTSPOT_BUYERS", "Hotspot buyers", "Phones that bought hotspot access (optionally in the last N days)", List.of("days")),
            new AudienceDefinition("CUSTOM_LIST", "Custom list", "Phone numbers and/or emails you provide", List.of("phones", "emails")),
            new AudienceDefinition("STAFF", "Staff", "Company administrators and managers", List.of()));

    /** Company customers, one row per user, with the same contact precedence as IbsCustomerDirectory. */
    static final String CUSTOMERS_CTE = """
            WITH cust AS (
                SELECT u.idxno, u.username,
                       COALESCE(NULLIF(TRIM(u.full_name), ''), NULLIF(TRIM(c.full_name), ''), u.username) AS name,
                       COALESCE(NULLIF(c.phone_number, ''), NULLIF(u.phone_number, '')) AS phone,
                       COALESCE(NULLIF(u.email, ''), NULLIF(c.email, '')) AS email,
                       COALESCE(NULLIF(u.company_id, ''), NULLIF(c.company_id, '')) AS company_id,
                       COALESCE(NULLIF(u.station_id, ''), NULLIF(c.station_id, '')) AS station_id
                  FROM users u
                  LEFT JOIN customers c ON c.username = u.username
                 WHERE u.role = '05' AND COALESCE(u.isactive, true)
            )
            """;

    static final String ACTIVE_SUB = """
            EXISTS (SELECT 1 FROM pppoe_subscriptions s
                     WHERE s.customer_idxno = cust.idxno AND s.status = 'ACTIVE' AND s.expiry_date >= :today %s)
            """;

    static final String HOTSPOT_BUYERS = """
            SELECT DISTINCT ON (hs.client_phone) NULL::bigint AS idxno, NULL AS username, NULL AS name,
                   hs.client_phone AS phone, NULL AS email
              FROM hotspot_session hs
             WHERE hs.company_id = :tenant AND hs.client_phone IS NOT NULL AND hs.client_phone <> ''
               AND hs.session_status IN ('ACTIVE', 'EXPIRED') %s
             ORDER BY hs.client_phone
            """;

    static final String STAFF = """
            SELECT u.idxno, u.username, COALESCE(NULLIF(TRIM(u.full_name), ''), u.username) AS name,
                   NULLIF(u.phone_number, '') AS phone, NULLIF(u.email, '') AS email
              FROM users u
             WHERE u.company_id = :tenant AND u.role IN (:roles) AND COALESCE(u.isactive, true)
             ORDER BY u.idxno
            """;

    private static final RowMapper<AlertRecipient> RECIPIENT = (rs, i) ->
            new AlertRecipient(rs.getString("name"), rs.getString("phone"), rs.getString("email"),
                    rs.getString("username"), Map.of());

    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public List<AudienceDefinition> audiences() {
        return AUDIENCES;
    }

    @Override
    public List<AlertRecipient> resolve(String tenantId, String audienceType, Map<String, Object> filter, int limit) {
        Query q = build(tenantId, audienceType, filter);
        if (q.inline() != null) {
            return limit > 0 ? q.inline().stream().limit(limit).toList() : q.inline();
        }
        String sql = limit > 0 ? q.sql() + " LIMIT " + limit : q.sql();
        return jdbc.query(sql, q.params(), RECIPIENT);
    }

    @Override
    public long count(String tenantId, String audienceType, Map<String, Object> filter) {
        Query q = build(tenantId, audienceType, filter);
        if (q.inline() != null) {
            return q.inline().size();
        }
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM (" + q.sql() + ") audience", q.params(), Long.class);
        return n == null ? 0 : n;
    }

    /** Either SQL to run, or an in-memory list (custom lists). */
    private record Query(String sql, MapSqlParameterSource params, List<AlertRecipient> inline) {
    }

    private Query build(String tenantId, String audienceType, Map<String, Object> filter) {
        if (tenantId == null) {
            throw new IllegalArgumentException("A company is required for an audience.");
        }
        Map<String, Object> f = filter == null ? Map.of() : filter;
        LocalDate today = LocalDate.now();
        MapSqlParameterSource p = new MapSqlParameterSource("tenant", tenantId).addValue("today", Date.valueOf(today));
        String select = CUSTOMERS_CTE + "SELECT idxno, username, name, phone, email FROM cust WHERE company_id = :tenant ";
        String order = " ORDER BY idxno";

        return switch (audienceType == null ? "" : audienceType) {
            case "ALL_CUSTOMERS" -> new Query(select + order, p, null);
            case "ACTIVE" -> new Query(select + "AND " + ACTIVE_SUB.formatted("") + order, p, null);
            case "EXPIRED" -> new Query(select
                    + "AND EXISTS (SELECT 1 FROM pppoe_subscriptions s WHERE s.customer_idxno = cust.idxno) "
                    + "AND NOT " + ACTIVE_SUB.formatted("") + order, p, null);
            case "EXPIRING_IN_DAYS" -> {
                int days = intFilter(f, "days", 1, 60);
                p.addValue("until", Date.valueOf(today.plusDays(days)));
                yield new Query(select + "AND " + ACTIVE_SUB.formatted("AND s.expiry_date <= :until") + order, p, null);
            }
            case "BY_STATION" -> {
                p.addValue("station", textFilter(f, "stationId"));
                yield new Query(select + "AND station_id = :station" + order, p, null);
            }
            case "BY_PACKAGE" -> {
                p.addValue("package", uuidFilter(f, "packageId"));
                yield new Query(select + "AND " + ACTIVE_SUB.formatted("AND s.package_id = :package") + order, p, null);
            }
            case "HOTSPOT_BUYERS" -> {
                String since = "";
                if (f.get("days") != null) {
                    p.addValue("since", java.sql.Timestamp.valueOf(today.minusDays(intFilter(f, "days", 1, 365)).atStartOfDay()));
                    since = "AND hs.created_at >= :since";
                }
                yield new Query(HOTSPOT_BUYERS.formatted(since), p, null);
            }
            case "STAFF" -> new Query(STAFF, p.addValue("roles", IbsCustomerDirectory.STAFF_ROLES), null);
            case "CUSTOM_LIST" -> new Query(null, null, customList(f));
            default -> throw new IllegalArgumentException("Unknown audience '" + audienceType + "'. Available: "
                    + AUDIENCES.stream().map(AudienceDefinition::code).toList());
        };
    }

    private static List<AlertRecipient> customList(Map<String, Object> f) {
        List<AlertRecipient> list = new ArrayList<>();
        listFilter(f, "phones").forEach(phone -> list.add(AlertRecipient.phoneOnly(null, phone)));
        listFilter(f, "emails").forEach(email -> list.add(AlertRecipient.emailOnly(email)));
        if (list.isEmpty()) {
            throw new IllegalArgumentException("A custom list needs at least one phone (filter.phones) or email (filter.emails).");
        }
        return list;
    }

    private static int intFilter(Map<String, Object> f, String key, int min, int max) {
        Object raw = f.get(key);
        try {
            int value = raw instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(raw).trim());
            if (value < min || value > max) {
                throw new IllegalArgumentException(key + " must be between " + min + " and " + max + ".");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("filter." + key + " must be a whole number.");
        }
    }

    private static String textFilter(Map<String, Object> f, String key) {
        Object raw = f.get(key);
        if (raw == null || String.valueOf(raw).isBlank()) {
            throw new IllegalArgumentException("filter." + key + " is required.");
        }
        return String.valueOf(raw).trim();
    }

    private static UUID uuidFilter(Map<String, Object> f, String key) {
        String value = textFilter(f, key);
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("filter." + key + " must be a package id (UUID).");
        }
    }

    private static List<String> listFilter(Map<String, Object> f, String key) {
        Object raw = f.get(key);
        if (raw instanceof Collection<?> items) {
            return items.stream().filter(Objects::nonNull).map(String::valueOf).map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
        if (raw instanceof String s && !s.isBlank()) {
            return Arrays.stream(s.split("[,;\\n]+")).map(String::trim).filter(v -> !v.isEmpty()).toList();
        }
        return List.of();
    }
}
