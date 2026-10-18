package com.ikonex.ibs_api.network.uplink;

import java.time.Duration;

/**
 * Decides whether a router's internet source is working, from signals that do not depend on
 * logging in to the router, plus the router's own check when it can be run.
 * <pre>
 *  WireGuard tunnel   RADIUS from router   verdict
 *  silent             silent               DOWN          no contact at all: power, uplink or router
 *  silent             current              TUNNEL_FAULT  customers online, management is blind
 *  up                 (any)                UP, or DEGRADED when the router's own check shows
 *                                          no default route, failing or slow pings, or under
 *                                          0.1 Mbps on the WAN while customers are online
 * </pre>
 * A router that is not a WireGuard peer is UNKNOWN unless RADIUS shows it working.
 */
public final class UplinkVerdict {

    public enum Status { UP, DEGRADED, TUNNEL_FAULT, DOWN, UNKNOWN }

    /** WireGuard re-handshakes about every 2 minutes on a live tunnel with keepalive. */
    static final Duration TUNNEL_SILENT_AFTER = Duration.ofMinutes(5);
    /** RADIUS interim updates every 5 minutes; the live-sessions page allows three. */
    static final Duration RADIUS_SILENT_AFTER = Duration.ofMinutes(15);
    static final int PING_LOSS_DEGRADED_PCT = 50;
    static final int PING_SLOW_MS = 1_000;
    /** The owner's figure: a working Starlink link carries far more than this with customers on it. */
    static final long WAN_STARVED_BPS = 100_000;
    static final int WAN_STARVED_MIN_CUSTOMERS = 5;

    /** What the router reported about itself; any field may be null when it could not be read. */
    public record RouterView(Boolean defaultRouteOk, Boolean wanRunning, Integer pingLossPct, Integer pingAvgMs,
                             Long wanRxBps, Long wanTxBps) {
    }

    public record Result(Status status, String reason) {
    }

    private UplinkVerdict() {
    }

    /**
     * @param isPeer        the router's tunnel address is a WireGuard peer of the server
     * @param handshakeAge  time since the last handshake; null = never
     * @param radiusAge     time since the router last sent RADIUS accounting; null = none recently
     * @param radiusOnline  customers the router is accounting for now
     * @param view          the router's own check; null when it was not run or failed
     */
    public static Result decide(boolean isPeer, Duration handshakeAge, Duration radiusAge, int radiusOnline,
                                RouterView view) {
        boolean radiusCurrent = radiusAge != null && radiusAge.compareTo(RADIUS_SILENT_AFTER) <= 0;
        if (!isPeer) {
            return radiusCurrent
                    ? new Result(Status.UP, "Not on the management tunnel; RADIUS shows " + radiusOnline + " customers online")
                    : new Result(Status.UNKNOWN, "Not on the management tunnel and no recent RADIUS: cannot be checked");
        }
        boolean tunnelUp = handshakeAge != null && handshakeAge.compareTo(TUNNEL_SILENT_AFTER) <= 0;
        if (!tunnelUp) {
            String tunnel = handshakeAge == null ? "the tunnel never connected" : "tunnel silent for " + human(handshakeAge);
            if (radiusCurrent) {
                return new Result(Status.TUNNEL_FAULT, radiusOnline + " customers online, but " + tunnel
                        + ": management, disconnects and checks cannot reach the router");
            }
            String radius = radiusAge == null ? "no RADIUS recently" : "RADIUS silent for " + human(radiusAge);
            return new Result(Status.DOWN, "No contact: " + tunnel + ", " + radius);
        }
        if (view == null) {
            return new Result(Status.UP, "Tunnel up; the router's own check could not be run");
        }
        if (Boolean.FALSE.equals(view.defaultRouteOk())) {
            return new Result(Status.DEGRADED, "The router has no working route to the internet");
        }
        if (Boolean.FALSE.equals(view.wanRunning())) {
            return new Result(Status.DEGRADED, "The router's internet (WAN) port is down");
        }
        if (view.pingLossPct() != null && view.pingLossPct() >= 100) {
            return new Result(Status.DEGRADED, "The router cannot reach the internet: every ping was lost");
        }
        if (view.pingLossPct() != null && view.pingLossPct() >= PING_LOSS_DEGRADED_PCT) {
            return new Result(Status.DEGRADED, "Internet from the router is unreliable: " + view.pingLossPct() + "% of pings lost");
        }
        if (view.pingAvgMs() != null && view.pingAvgMs() > PING_SLOW_MS) {
            return new Result(Status.DEGRADED, "Internet from the router is very slow: pings take " + view.pingAvgMs() + " ms");
        }
        if (view.wanRxBps() != null && view.wanTxBps() != null
                && view.wanRxBps() + view.wanTxBps() < WAN_STARVED_BPS && radiusOnline >= WAN_STARVED_MIN_CUSTOMERS) {
            return new Result(Status.DEGRADED, "Uplink carrying under 0.1 Mbps with " + radiusOnline + " customers online");
        }
        return new Result(Status.UP, "Internet reachable from the router");
    }

    static String human(Duration d) {
        long minutes = d.toMinutes();
        if (minutes < 1) return d.toSeconds() + " s";
        if (minutes < 120) return minutes + " min";
        long hours = d.toHours();
        if (hours < 48) return hours + " h " + (minutes % 60) + " min";
        return d.toDays() + " days";
    }
}
