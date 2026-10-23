package com.ikonex.ibs_api.network.uplink;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Decides whether a router's internet source is working, from signals that do not depend on
 * logging in to the router, plus the router's own check when it can be run.
 * <pre>
 *  WireGuard tunnel   RADIUS from router   verdict
 *  silent             silent               DOWN          no contact at all: power, uplink or router
 *  silent             current              TUNNEL_FAULT  customers online, management is blind
 *  up                 (any)                UP, SLOW or DEGRADED from the router's own pings
 * </pre>
 * A router that is not a WireGuard peer is UNKNOWN unless RADIUS shows it working.
 * <p>
 * The router's pings to the internet decide, judged over the last {@link #WINDOW} of stored checks
 * and against the router's own latency when the site is quiet ({@link Window#baselineMs()}). One
 * burst of pings is too few: on 20-22 Oct ADRINOLD-WESTLANDS (Starlink) lost pings in a third of
 * its checks and ran 130-180 ms against 28 ms at night from noon to 23:00, and the panel still
 * said "Internet up" because no single check crossed a line. The thresholds come from replaying
 * the stored checks of 15-22 Oct (owner's query, 23 Oct).
 * </p>
 * Not inputs any more: the "ibs-wan" list's ports being down, and the WAN bit rate. The list can
 * name a port that is no longer the uplink (BEDAK-UJAMAA 2, whose internet is a VLAN on the SFP
 * port, was "Internet poor: WAN port down" while its pings were clean); a low bit rate is a quiet
 * site, not a bad line. A list that does not hold the real uplink is reported separately
 * ({@link UplinkStore.Check#drift()}).
 */
public final class UplinkVerdict {

    public enum Status { UP, SLOW, DEGRADED, TUNNEL_FAULT, DOWN, UNKNOWN }

    /** WireGuard re-handshakes about every 2 minutes on a live tunnel with keepalive. */
    static final Duration TUNNEL_SILENT_AFTER = Duration.ofMinutes(5);
    /** RADIUS interim updates every 5 minutes; the live-sessions page allows three. */
    static final Duration RADIUS_SILENT_AFTER = Duration.ofMinutes(15);

    /** The stretch of stored checks a verdict is drawn from. */
    static final Duration WINDOW = Duration.ofMinutes(15);
    /** Checks with pings needed in the window before it is judged; with fewer the latest check alone decides. */
    static final int MIN_WINDOW_CHECKS = 5;
    static final int SLOW_LOSS_PCT = 4;
    static final int POOR_LOSS_PCT = 15;
    /** Milliseconds above the router's quiet-time latency: queueing on a full or congested line. */
    static final int SLOW_EXTRA_MS = 30;
    static final int POOR_EXTRA_MS = 150;
    /** The router's public address or port changed this often in the window: its line keeps reconnecting. */
    static final int POOR_RECONNECTS = 2;

    /** For the latest check alone, when the window holds too few. */
    static final int PING_LOSS_DEGRADED_PCT = 50;
    static final int PING_SLOW_MS = 1_000;

    /**
     * What the router reported about itself; any field may be null when it could not be read.
     *
     * @param uplinkInterface the interface its active default route leaves by
     * @param wanList         the members of its "ibs-wan" list; empty when there is no list
     * @param pingSent        pings sent in the latest burst
     */
    public record RouterView(Boolean defaultRouteOk, Boolean wanRunning, Integer pingLossPct, Integer pingAvgMs,
                             Long wanRxBps, Long wanTxBps, String uplinkInterface, List<String> wanList,
                             Integer pingSent, Integer pingJitterMs) {
    }

    /**
     * The router's pings over the last {@link #WINDOW}, the latest check included.
     *
     * @param checks     checks in the window that have pings
     * @param lossPct    pings lost of all sent in the window
     * @param avgMs      mean round trip of the replies
     * @param baselineMs the router's latency when quiet (low percentile over 7 days); null when not known yet
     * @param reconnects times the router's public address or port changed in the window
     */
    public record Window(int checks, Integer lossPct, Integer avgMs, Integer baselineMs, int reconnects) {

        Integer extraMs() {
            return avgMs == null || baselineMs == null ? null : avgMs - baselineMs;
        }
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
     * @param window        the stored checks of the last {@link #WINDOW}; null when not read
     */
    public static Result decide(boolean isPeer, Duration handshakeAge, Duration radiusAge, int radiusOnline,
                                RouterView view, Window window) {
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
        if (view.pingLossPct() != null && view.pingLossPct() >= 100) {
            return new Result(Status.DEGRADED, "The router cannot reach the internet: every ping was lost");
        }
        if (window != null && window.checks() >= MIN_WINDOW_CHECKS) {
            return judgeWindow(window);
        }
        if (view.pingLossPct() != null && view.pingLossPct() >= PING_LOSS_DEGRADED_PCT) {
            return new Result(Status.DEGRADED, "Internet from the router is unreliable: " + view.pingLossPct() + "% of pings lost");
        }
        if (view.pingAvgMs() != null && view.pingAvgMs() > PING_SLOW_MS) {
            return new Result(Status.DEGRADED, "Internet from the router is very slow: pings take " + view.pingAvgMs() + " ms");
        }
        return new Result(Status.UP, "Internet reachable from the router");
    }

    private static Result judgeWindow(Window w) {
        Integer loss = w.lossPct();
        Integer extra = w.extraMs();
        String last = " (last " + WINDOW.toMinutes() + " min)";

        List<String> poor = new ArrayList<>();
        if (loss != null && loss >= POOR_LOSS_PCT) poor.add(loss + "% of pings lost");
        if (extra != null && extra >= POOR_EXTRA_MS) poor.add(latency(w));
        if (w.reconnects() >= POOR_RECONNECTS) poor.add("the connection was re-established " + w.reconnects() + " times");
        if (!poor.isEmpty()) {
            return new Result(Status.DEGRADED, "Internet unreliable: " + String.join(", ", poor) + last);
        }

        List<String> slow = new ArrayList<>();
        if (loss != null && loss >= SLOW_LOSS_PCT) slow.add(loss + "% of pings lost");
        if (extra != null && extra >= SLOW_EXTRA_MS) slow.add(latency(w));
        if (!slow.isEmpty()) {
            return new Result(Status.SLOW, "Internet slow: " + String.join(", ", slow) + last);
        }

        String figures = loss == null ? "" : " (last " + WINDOW.toMinutes() + " min: " + loss + "% loss"
                + (w.avgMs() == null ? "" : ", " + w.avgMs() + " ms") + ")";
        return new Result(Status.UP, "Internet reachable from the router" + figures);
    }

    private static String latency(Window w) {
        return "pings take " + w.avgMs() + " ms against " + w.baselineMs() + " ms when the site is quiet";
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
