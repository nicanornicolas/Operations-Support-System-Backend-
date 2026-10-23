package com.ikonex.ibs_api.network.uplink;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

/** Reads behind the router contact panel. Each runs under the caller's company (row security). */
@Repository
@RequiredArgsConstructor
public class RouterContactStore {

    private final JdbcTemplate jdbc;

    /** Last time each channel was heard, from the stored checks (14 days). Times are null when never. */
    public record Signals(Instant historyFrom, Instant lastTunnelAt, Instant lastSignInReportAt, Instant lastLoginAt,
                          Instant lastGoodAt) {
    }

    /** One public address the router was seen from, and when. */
    public record Address(String ip, String provider, Instant at) {
    }

    /** The router's device record and its zero-touch setup commands. */
    public record Device(long id, boolean hasKey, String key, int commands, int completedCommands,
                         RouterContact.SetupCommand lastCommand) {
    }

    /**
     * A check logged in to the router when the login did not fail and at least one of the router's
     * own readings came back. Checks made while the tunnel was down did not try.
     */
    static final String LOGGED_IN = "probe_error IS DISTINCT FROM '" + RouterUplinkCollector.LOGIN_FAILED.replace("'", "''") + "'"
            + " AND (default_route_ok IS NOT NULL OR wan_running IS NOT NULL OR ping_loss_pct IS NOT NULL"
            + " OR wan_rx_bps IS NOT NULL)";

    public Signals signals(long routerId) {
        return jdbc.queryForObject("""
                SELECT min(checked_at) AS history_from,
                       max(checked_at - make_interval(secs => handshake_age_s)) AS last_tunnel,
                       max(checked_at - make_interval(secs => radius_age_s)) AS last_radius,
                       max(checked_at) FILTER (WHERE %s) AS last_login,
                       max(checked_at) FILTER (WHERE status IN ('UP', 'SLOW', 'DEGRADED')) AS last_good
                FROM router_uplink_checks WHERE router_idxno = ?
                """.formatted(LOGGED_IN), (rs, i) -> new Signals(instant(rs, "history_from"), instant(rs, "last_tunnel"),
                instant(rs, "last_radius"), instant(rs, "last_login"), instant(rs, "last_good")), routerId);
    }

    /** The first check after {@code lastGoodAt} (after any time when null): when contact was lost. */
    public Instant firstCheckAfter(long routerId, Instant lastGoodAt) {
        return jdbc.queryForObject("""
                SELECT min(checked_at) AS first_after FROM router_uplink_checks
                WHERE router_idxno = ? AND (CAST(? AS timestamptz) IS NULL OR checked_at > CAST(? AS timestamptz))
                """, (rs, i) -> instant(rs, "first_after"), routerId, ts(lastGoodAt), ts(lastGoodAt));
    }

    /** The latest check from an address other than {@code current}; null when there is none. */
    public Address previousAddress(long routerId, String current) {
        List<Address> rows = jdbc.query("""
                SELECT public_ip, provider, checked_at FROM router_uplink_checks
                WHERE router_idxno = ? AND public_ip IS NOT NULL AND public_ip <> ?
                ORDER BY checked_at DESC LIMIT 1
                """, (rs, i) -> new Address(rs.getString("public_ip"), rs.getString("provider"),
                instant(rs, "checked_at")), routerId, current);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** The first check from {@code current} after {@code after} (after any time when null). */
    public Instant addressSince(long routerId, String current, Instant after) {
        return jdbc.queryForObject("""
                SELECT min(checked_at) AS since FROM router_uplink_checks
                WHERE router_idxno = ? AND public_ip = ?
                  AND (CAST(? AS timestamptz) IS NULL OR checked_at > CAST(? AS timestamptz))
                """, (rs, i) -> instant(rs, "since"), routerId, current, ts(after), ts(after));
    }

    /**
     * The router's device record, chosen as the router page chooses it, with its latest setup
     * command. Setup command times are stored in East Africa time without a zone.
     */
    public Device device(long routerId) {
        List<Device> rows = jdbc.query("""
                SELECT nd.id, nd.wireguard_public_key,
                       (SELECT count(*) FROM provisioning_sessions s WHERE s.device_id = nd.id) AS commands,
                       (SELECT count(*) FROM provisioning_sessions s WHERE s.device_id = nd.id
                                                                        AND s.status = 'COMPLETED') AS completed,
                       ps.status, ps.created_at, ps.delivered_at, ps.updated_at, ps.expires_at
                FROM network_device nd
                LEFT JOIN LATERAL (
                    SELECT status, created_at, delivered_at, updated_at, expires_at FROM provisioning_sessions s
                    WHERE s.device_id = nd.id ORDER BY s.created_at DESC LIMIT 1
                ) ps ON TRUE
                WHERE nd.router_id = ?
                ORDER BY nd.active DESC NULLS LAST, nd.created_at DESC NULLS LAST, nd.id DESC
                LIMIT 1
                """, (rs, i) -> {
            String key = rs.getString("wireguard_public_key");
            RouterContact.SetupCommand last = rs.getString("status") == null ? null
                    : new RouterContact.SetupCommand(rs.getString("status"), eat(rs, "created_at"),
                    eat(rs, "delivered_at"), eat(rs, "updated_at"), eat(rs, "expires_at"));
            return new Device(rs.getLong("id"), key != null && !key.isBlank(), key, rs.getInt("commands"),
                    rs.getInt("completed"), last);
        }, routerId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static Instant eat(ResultSet rs, String column) throws SQLException {
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.atZone(RouterContact.EAT).toInstant();
    }

    private static Timestamp ts(Instant when) {
        return when == null ? null : Timestamp.from(when);
    }
}
