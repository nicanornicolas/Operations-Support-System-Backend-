package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.security.Roles;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Router down / back up / discovered alerts. Down and back up go to the company's admins
 * (who also get a text when it goes down), the support staff of the router's station and the
 * investor who holds the router. Read under the company's own binding.
 */
@Component
@RequiredArgsConstructor
public class RouterStaffAlerts {

    static final Set<String> STATION_STAFF = Set.of(Roles.CUSTOMER_SERVICE, Roles.FINANCE_MANAGER);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);

    private final JdbcTemplate jdbc;

    private record Outage(long routerId, String router, String station, Long stationIdxno, Timestamp startedAt,
                          Timestamp resolvedAt, String cause) { }

    /** The alert for an outage that has lasted {@code afterMinutes}; null when it cannot be read. */
    public StaffAlert down(UUID outageId, UUID tenantId, int afterMinutes) {
        Outage o = read(outageId);
        if (o == null) {
            return null;
        }
        String name = o.router() == null ? "Router " + o.routerId() : o.router();
        String body = "Router " + name + (o.station() == null ? "" : " (" + o.station() + ")")
                + " has not answered for " + afterMinutes + " minutes.\n"
                + "Down since: " + format(o.startedAt()) + " (Nairobi time)\n\n"
                + "Customers on this router cannot connect. Hotspot customers whose sessions run through the outage "
                + "get their time back automatically when the router comes back after a power cut.";
        String sms = "IBS alert: router " + name + " has been unreachable for " + afterMinutes
                + " minutes. See Network > Outages.";
        return new StaffAlert(StaffAlertType.ROUTER_DOWN, tenantId, "router-down:" + outageId,
                "Router down: " + name, body, "/network/routers/" + o.routerId() + "/monitoring",
                sms.length() > 160 ? sms.substring(0, 160) : sms, audience(o));
    }

    public StaffAlert restored(UUID outageId, UUID tenantId) {
        Outage o = read(outageId);
        if (o == null) {
            return null;
        }
        String name = o.router() == null ? "Router " + o.routerId() : o.router();
        String lasted = o.startedAt() == null || o.resolvedAt() == null ? null
                : human(Duration.between(o.startedAt().toLocalDateTime(), o.resolvedAt().toLocalDateTime()));
        String cause = "POWER_LOSS".equals(o.cause()) ? "The router restarted: most likely a power cut."
                : "LINK_LOSS".equals(o.cause()) ? "The router stayed on: the connection to it was lost."
                : "The cause is not known yet.";
        String body = "Router " + name + (o.station() == null ? "" : " (" + o.station() + ")") + " answers again.\n"
                + "Down from " + format(o.startedAt()) + " to " + format(o.resolvedAt())
                + (lasted == null ? "" : " (" + lasted + ")") + ", Nairobi time.\n" + cause;
        String sms = "IBS: router " + name + " is back up" + (lasted == null ? "" : " after " + lasted) + ".";
        return new StaffAlert(StaffAlertType.ROUTER_RESTORED, tenantId, "router-up:" + outageId,
                "Router back up: " + name, body, "/network/routers/" + o.routerId() + "/monitoring",
                sms.length() > 160 ? sms.substring(0, 160) : sms, audience(o));
    }

    /** A router network discovery found that is not registered yet. */
    public static StaffAlert discovered(UUID tenantId, String ip, String mac, String port) {
        String body = "Network discovery found a router that is not registered yet.\n\n"
                + "IP address : " + ip + "\nMAC address: " + mac + "\nPort       : " + port + "\n\n"
                + "Finish its setup, or ignore it if it is not yours.";
        return new StaffAlert(StaffAlertType.ROUTER_DISCOVERED, tenantId,
                "router-discovered:" + (mac == null || mac.isBlank() ? ip : mac.toUpperCase()),
                "New router found: " + ip, body, "/network/routers", null,
                StaffAlert.Audience.roles(Set.of(Roles.COMPANY_ADMIN)));
    }

    private static StaffAlert.Audience audience(Outage o) {
        return StaffAlert.Audience.roles(Set.of(Roles.COMPANY_ADMIN))
                .withStation(STATION_STAFF, o.stationIdxno())
                .withRouterOwner(o.routerId());
    }

    private Outage read(UUID outageId) {
        return jdbc.query("""
                SELECT o.router_idxno, r.name, s.name AS station, r.station_idxno, o.started_at, o.resolved_at, o.cause
                  FROM network_outages o
                  JOIN network_routers r ON r.idxno = o.router_idxno
                  LEFT JOIN stations s ON s.idxno = r.station_idxno
                 WHERE o.id = ?
                """, rs -> rs.next() ? new Outage(rs.getLong(1), rs.getString(2), rs.getString(3),
                (Long) rs.getObject(4, Long.class), rs.getTimestamp(5), rs.getTimestamp(6), rs.getString(7)) : null,
                outageId);
    }

    private static String format(Timestamp at) {
        return at == null ? "unknown" : at.toLocalDateTime().format(TIME);
    }

    static String human(Duration d) {
        long minutes = Math.max(0, d.toMinutes());
        if (minutes < 60) {
            return minutes + " min";
        }
        long hours = minutes / 60;
        return hours < 48 ? hours + " h " + (minutes % 60) + " min" : (hours / 24) + " days " + (hours % 24) + " h";
    }
}
