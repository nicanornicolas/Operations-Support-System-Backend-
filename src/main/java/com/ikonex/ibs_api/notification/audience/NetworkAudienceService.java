package com.ikonex.ibs_api.notification.audience;

import com.ikonex.ibs_api.notification.promo.PromoText;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Who a company can message, placed on its network: region, location, station, MikroTik.
 * <ul>
 *   <li>PPPoE subscribers: the MikroTik their PPPoE line is on (the line's station when it has none)</li>
 *   <li>hotspot buyers: every number that paid for or redeemed hotspot access, at the MikroTik of
 *       its latest purchase</li>
 *   <li>customer accounts with no PPPoE line: their station</li>
 * </ul>
 * A MikroTik's station is its router's station, or the station written on the MikroTik itself
 * when that is a station number. Lapsed and suspended customers are included (a "please renew"
 * message is for them); deleted accounts are not. Always one company: every query names it.
 */
@Service
@RequiredArgsConstructor
public class NetworkAudienceService {

    /** At most this many people are listed on the screen; counts and sends cover everyone. */
    public static final int LISTED = 5000;

    private final NamedParameterJdbcTemplate jdbc;

    /** One person to reach. {@code key} identifies them in a send: U:&lt;users.idxno&gt; or P:&lt;2547...&gt;. */
    public record Person(String key, String kind, Long userId, String name, String phone, String email,
                         Long deviceId, String deviceName, Long stationId, String stationName,
                         Long locationId, String locationName, Long regionId, String regionName, Instant lastSeen) { }

    /** A place on the network, with how many people of each kind it holds. */
    public record Node(long id, Long parentId, String name, boolean active, int pppoe, int hotspot, int accounts) { }

    /** The company's network for the filters; {@code unplaced} people are on no known station. */
    public record Tree(List<Node> regions, List<Node> locations, List<Node> stations, List<Node> devices,
                       int unplaced) { }

    public record Listing(List<Person> people, int total, int withPhone, int withEmail, boolean truncated) { }

    private static final String NORM = PromoText.NORMALISE_SQL;

    private static final String PEOPLE = """
            WITH sh AS (
                SELECT s.idxno AS station_id, s.name AS station_name, l.idxno AS location_id, l.name AS location_name,
                       g.idxno AS region_id, g.name AS region_name
                  FROM stations s
                  LEFT JOIN locations l ON l.idxno = s.location_idxno
                  LEFT JOIN regions g ON g.idxno = l.region_idxno
                 WHERE s.tenant_id = :tenant
            ), dev AS (
                SELECT d.id AS device_id, d.name AS device_name, COALESCE(d.active, true) AS active,
                       COALESCE(r.station_idxno,
                                CASE WHEN btrim(d.station_id) ~ '^[0-9]+$' THEN btrim(d.station_id)::bigint END) AS station_id
                  FROM network_device d
                  LEFT JOIN network_routers r ON r.idxno = d.router_id
                 WHERE d.tenant_id = :tenant
            ), bought AS (
                SELECT hs.payer_phone AS phone, hs.device_id, hs.created_at AS at FROM hotspot_session hs
                 WHERE hs.tenant_id = :tenant AND (hs.mpesa_reference IS NOT NULL OR hs.redeemed_at IS NOT NULL)
                UNION ALL
                SELECT hs.client_phone, hs.device_id, hs.created_at FROM hotspot_session hs
                 WHERE hs.tenant_id = :tenant AND (hs.mpesa_reference IS NOT NULL OR hs.redeemed_at IS NOT NULL)
            ), hotspot AS (
                SELECT phone, device_id, at FROM (
                    SELECT %1$s AS phone, b.device_id, b.at,
                           row_number() OVER (PARTITION BY %1$s ORDER BY b.at DESC NULLS LAST) AS n
                      FROM bought b) x
                 WHERE n = 1 AND phone IS NOT NULL
                   AND (CAST(:days AS integer) IS NULL
                        OR at > (now() AT TIME ZONE 'Africa/Nairobi') - make_interval(days => CAST(:days AS integer)))
            ), people AS (
                SELECT 'PPPOE' AS kind, u.idxno AS user_id,
                       COALESCE(NULLIF(btrim(u.full_name), ''), u.username, pa.username) AS name,
                       %2$s AS phone, NULLIF(btrim(u.email), '') AS email,
                       pa.network_device_id AS device_id, pa.station_id AS station_id, pa.created_at AS at
                  FROM pppoe_accounts pa
                  JOIN users u ON u.idxno = pa.customer_idxno AND u.deleted_at IS NULL
                 WHERE pa.tenant_id = :tenant
                UNION ALL
                SELECT 'HOTSPOT', NULL, NULL, h.phone, NULL, h.device_id, NULL, h.at FROM hotspot h
                UNION ALL
                SELECT 'ACCOUNT', u.idxno, COALESCE(NULLIF(btrim(u.full_name), ''), u.username),
                       %2$s, NULLIF(btrim(u.email), ''), NULL,
                       CASE WHEN btrim(u.station_id) ~ '^[0-9]+$' THEN btrim(u.station_id)::bigint END, u.created_at
                  FROM users u
                 WHERE u.tenant_id = :tenant AND u.role = '05' AND u.deleted_at IS NULL
                   AND NOT EXISTS (SELECT 1 FROM pppoe_accounts pa WHERE pa.customer_idxno = u.idxno AND pa.tenant_id = :tenant)
            )
            SELECT p.kind, p.user_id, p.name, p.phone, p.email, p.device_id, dev.device_name, p.at,
                   sh.station_id, sh.station_name, sh.location_id, sh.location_name, sh.region_id, sh.region_name
              FROM people p
              LEFT JOIN dev ON dev.device_id = p.device_id
              LEFT JOIN sh ON sh.station_id = COALESCE(dev.station_id, p.station_id)
             WHERE p.kind = ANY(CAST(:kinds AS text[]))
               AND (cardinality(CAST(:regions AS bigint[])) = 0 OR sh.region_id = ANY(CAST(:regions AS bigint[])))
               AND (cardinality(CAST(:locations AS bigint[])) = 0 OR sh.location_id = ANY(CAST(:locations AS bigint[])))
               AND (cardinality(CAST(:stations AS bigint[])) = 0 OR sh.station_id = ANY(CAST(:stations AS bigint[])))
               AND (cardinality(CAST(:devices AS bigint[])) = 0 OR p.device_id = ANY(CAST(:devices AS bigint[])))
             ORDER BY p.kind, lower(COALESCE(p.name, p.phone))
            """.formatted(NORM.formatted("b.phone"), NORM.formatted("u.phone_number"));

    /** Everyone in scope, in a stable order. */
    public List<Person> people(UUID tenantId, AudienceScope requested) {
        AudienceScope scope = (requested == null ? AudienceScope.everyone() : requested).normalised();
        MapSqlParameterSource args = new MapSqlParameterSource()
                .addValue("tenant", tenantId)
                .addValue("days", scope.hotspotWithinDays())
                .addValue("kinds", "{" + String.join(",", scope.kinds().isEmpty() ? AudienceScope.KINDS : scope.kinds()) + "}")
                .addValue("regions", array(scope.regionIds()))
                .addValue("locations", array(scope.locationIds()))
                .addValue("stations", array(scope.stationIds()))
                .addValue("devices", array(scope.deviceIds()));
        return jdbc.query(PEOPLE, args, (rs, n) -> {
            String kind = rs.getString("kind");
            Long userId = (Long) rs.getObject("user_id", Long.class);
            String phone = rs.getString("phone");
            Timestamp at = rs.getTimestamp("at");
            return new Person(userId != null ? "U:" + userId : "P:" + phone, kind, userId, rs.getString("name"), phone,
                    usableEmail(rs.getString("email")), (Long) rs.getObject("device_id", Long.class),
                    rs.getString("device_name"), (Long) rs.getObject("station_id", Long.class),
                    rs.getString("station_name"), (Long) rs.getObject("location_id", Long.class),
                    rs.getString("location_name"), (Long) rs.getObject("region_id", Long.class),
                    rs.getString("region_name"), at == null ? null : at.toInstant());
        });
    }

    /** People in scope for the screen: at most {@link #LISTED}, with counts over everyone. */
    public Listing listing(UUID tenantId, AudienceScope scope) {
        List<Person> all = people(tenantId, scope);
        int withPhone = (int) all.stream().filter(p -> p.phone() != null).count();
        int withEmail = (int) all.stream().filter(p -> p.email() != null).count();
        return new Listing(all.size() > LISTED ? all.subList(0, LISTED) : all, all.size(), withPhone, withEmail,
                all.size() > LISTED);
    }

    /** The company's regions, locations, stations and MikroTiks, each with how many people it holds. */
    public Tree tree(UUID tenantId) {
        Map<Long, int[]> perDevice = new LinkedHashMap<>();
        Map<Long, int[]> perStation = new LinkedHashMap<>();
        int unplaced = 0;
        for (Person p : people(tenantId, AudienceScope.everyone())) {
            int slot = "PPPOE".equals(p.kind()) ? 0 : "HOTSPOT".equals(p.kind()) ? 1 : 2;
            if (p.deviceId() != null) {
                perDevice.computeIfAbsent(p.deviceId(), k -> new int[3])[slot]++;
            }
            if (p.stationId() != null) {
                perStation.computeIfAbsent(p.stationId(), k -> new int[3])[slot]++;
            } else {
                unplaced++;
            }
        }
        MapSqlParameterSource t = new MapSqlParameterSource("tenant", tenantId);
        List<Node> devices = jdbc.query("""
                SELECT d.id, COALESCE(r.station_idxno,
                              CASE WHEN btrim(d.station_id) ~ '^[0-9]+$' THEN btrim(d.station_id)::bigint END) AS station_id,
                       d.name, COALESCE(d.active, true) AS active
                  FROM network_device d LEFT JOIN network_routers r ON r.idxno = d.router_id
                 WHERE d.tenant_id = :tenant
                 ORDER BY lower(d.name)
                """, t, (rs, n) -> node(rs.getLong(1), (Long) rs.getObject(2, Long.class), rs.getString(3),
                rs.getBoolean(4), perDevice.get(rs.getLong(1))));
        List<Node> stations = jdbc.query("""
                SELECT s.idxno, s.location_idxno, s.name, COALESCE(s.is_active, true)
                  FROM stations s WHERE s.tenant_id = :tenant ORDER BY lower(s.name)
                """, t, (rs, n) -> node(rs.getLong(1), (Long) rs.getObject(2, Long.class), rs.getString(3),
                rs.getBoolean(4), perStation.get(rs.getLong(1))));
        List<Node> locations = rollUp(jdbc.query("""
                SELECT l.idxno, l.region_idxno, l.name, COALESCE(l.is_active, true)
                  FROM locations l
                 WHERE l.tenant_id = :tenant OR l.idxno IN (SELECT s.location_idxno FROM stations s WHERE s.tenant_id = :tenant)
                 ORDER BY lower(l.name)
                """, t, (rs, n) -> node(rs.getLong(1), (Long) rs.getObject(2, Long.class), rs.getString(3),
                rs.getBoolean(4), null)), stations);
        List<Node> regions = rollUp(jdbc.query("""
                SELECT g.idxno, NULL::bigint, g.name, COALESCE(g.is_active, true) FROM regions g
                 WHERE g.idxno IN (SELECT l.region_idxno FROM locations l
                                    WHERE l.tenant_id = :tenant
                                       OR l.idxno IN (SELECT s.location_idxno FROM stations s WHERE s.tenant_id = :tenant))
                 ORDER BY lower(g.name)
                """, t, (rs, n) -> node(rs.getLong(1), null, rs.getString(3), rs.getBoolean(4), null)), locations);
        return new Tree(regions, locations, stations, devices, unplaced);
    }

    /** Each parent's counts are the sum of its children's. */
    private static List<Node> rollUp(List<Node> parents, List<Node> children) {
        Map<Long, List<Node>> byParent = children.stream().filter(c -> c.parentId() != null)
                .collect(Collectors.groupingBy(Node::parentId));
        List<Node> out = new ArrayList<>();
        for (Node p : parents) {
            List<Node> mine = byParent.getOrDefault(p.id(), List.of());
            out.add(new Node(p.id(), p.parentId(), p.name(), p.active(),
                    mine.stream().mapToInt(Node::pppoe).sum(), mine.stream().mapToInt(Node::hotspot).sum(),
                    mine.stream().mapToInt(Node::accounts).sum()));
        }
        out.sort(Comparator.comparing(n -> n.name() == null ? "" : n.name().toLowerCase()));
        return out;
    }

    private static Node node(long id, Long parentId, String name, boolean active, int[] counts) {
        int[] c = counts == null ? new int[3] : counts;
        return new Node(id, parentId, name, active, c[0], c[1], c[2]);
    }

    static String array(List<Long> ids) {
        return "{" + ids.stream().map(String::valueOf).collect(Collectors.joining(",")) + "}";
    }

    static String usableEmail(String email) {
        if (email == null) {
            return null;
        }
        String trimmed = email.trim();
        return trimmed.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") ? trimmed : null;
    }
}
