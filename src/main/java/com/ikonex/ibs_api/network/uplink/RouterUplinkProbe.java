package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The router's own view of its internet source, read over the RouterOS API. Read-only.
 * <ul>
 *   <li>default route: an active 0.0.0.0/0 route;</li>
 *   <li>WAN link: the interfaces of the ZTP list "ibs-wan" are running;</li>
 *   <li>internet: 3 pings to 1.1.1.1 (8.8.8.8 if all are lost), loss and average time;</li>
 *   <li>WAN traffic: current bit rate on the "ibs-wan" interfaces.</li>
 * </ul>
 * Each part that cannot be read stays null and is named in {@link Reading#notes()}; a router whose
 * API user may not ping (no "test" policy) still gets the rest.
 */
public final class RouterUplinkProbe {

    static final String WAN_LIST = "ibs-wan";
    static final String[] PING_TARGETS = {"1.1.1.1", "8.8.8.8"};
    private static final Pattern DURATION_PART = Pattern.compile("(\\d+(?:\\.\\d+)?)(ms|us|s|m|h)");

    public record Reading(UplinkVerdict.RouterView view, List<String> notes) {
    }

    private RouterUplinkProbe() {
    }

    public static Reading read(MikrotikConnection conn) {
        List<String> notes = new ArrayList<>();
        Boolean defaultRoute = null;
        Boolean wanRunning = null;
        Integer loss = null;
        Integer avgMs = null;
        Long rx = null;
        Long tx = null;

        try {
            defaultRoute = hasActiveDefaultRoute(records(conn.executeCommand("/ip/route/print", "?dst-address=0.0.0.0/0")));
        } catch (Exception e) {
            notes.add("route: " + e.getMessage());
        }

        List<String> wan = List.of();
        try {
            wan = records(conn.executeCommand("/interface/list/member/print", "?list=" + WAN_LIST)).stream()
                    .map(r -> r.get("interface")).filter(n -> n != null && !n.isBlank()).toList();
            if (wan.isEmpty()) {
                notes.add("no " + WAN_LIST + " interface list on this router");
            } else {
                wanRunning = anyRunning(records(conn.executeCommand("/interface/print")), wan);
            }
        } catch (Exception e) {
            notes.add("wan: " + e.getMessage());
        }

        for (String target : PING_TARGETS) {
            try {
                PingResult ping = parsePing(records(conn.executeCommand("/ping", "=address=" + target, "=count=3")));
                loss = ping.lossPct();
                avgMs = ping.avgMs();
                if (loss == null || loss < 100) {
                    break;
                }
            } catch (Exception e) {
                notes.add("ping " + target + ": " + e.getMessage());
                break; // a refused ping (no "test" policy) is refused for every target
            }
        }

        if (!wan.isEmpty()) {
            try {
                long sumRx = 0;
                long sumTx = 0;
                for (Map<String, String> row : records(conn.executeCommand("/interface/monitor-traffic",
                        "=interface=" + String.join(",", wan), "=once="))) {
                    sumRx += parseLong(row.get("rx-bits-per-second"));
                    sumTx += parseLong(row.get("tx-bits-per-second"));
                }
                rx = sumRx;
                tx = sumTx;
            } catch (Exception e) {
                notes.add("traffic: " + e.getMessage());
            }
        }
        return new Reading(new UplinkVerdict.RouterView(defaultRoute, wanRunning, loss, avgMs, rx, tx), notes);
    }

    static boolean hasActiveDefaultRoute(List<Map<String, String>> routes) {
        return routes.stream().anyMatch(r -> "0.0.0.0/0".equals(r.get("dst-address"))
                && "true".equals(r.get("active")) && !"true".equals(r.get("disabled")));
    }

    static boolean anyRunning(List<Map<String, String>> interfaces, List<String> names) {
        return interfaces.stream().anyMatch(i -> names.contains(i.get("name"))
                && "true".equals(i.get("running")) && !"true".equals(i.get("disabled")));
    }

    record PingResult(Integer lossPct, Integer avgMs) {
    }

    /**
     * RouterOS answers /ping with one record per probe; the last carries the running totals
     * (sent, received, packet-loss, avg-rtt). avg-rtt is a RouterOS duration such as "23ms",
     * "23ms456us" or "1s200ms"; it is absent when nothing came back.
     */
    static PingResult parsePing(List<Map<String, String>> replies) {
        if (replies.isEmpty()) {
            return new PingResult(null, null);
        }
        Map<String, String> last = replies.get(replies.size() - 1);
        Integer loss = null;
        String lossText = last.get("packet-loss");
        if (lossText != null) {
            loss = (int) parseLong(lossText);
        } else if (last.get("sent") != null && last.get("received") != null) {
            long sent = parseLong(last.get("sent"));
            long received = parseLong(last.get("received"));
            loss = sent == 0 ? null : (int) ((sent - received) * 100 / sent);
        }
        Integer avg = durationMillis(last.get("avg-rtt"));
        return new PingResult(loss, avg);
    }

    /** "1s200ms" = 1200, "23ms456us" = 23, "800us" = 0; null when absent or unreadable. */
    static Integer durationMillis(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher m = DURATION_PART.matcher(text.trim());
        double millis = 0;
        boolean any = false;
        while (m.find()) {
            any = true;
            double value = Double.parseDouble(m.group(1));
            millis += switch (m.group(2)) {
                case "h" -> value * 3_600_000;
                case "m" -> value * 60_000;
                case "s" -> value * 1_000;
                case "ms" -> value;
                default -> value / 1_000; // us
            };
        }
        return any ? (int) Math.round(Math.floor(millis)) : null;
    }

    private static List<Map<String, String>> records(List<Map<String, String>> reply) {
        return reply.stream().filter(RouterOsReplies::isRecord).toList();
    }

    private static long parseLong(String value) {
        if (value == null) return 0L;
        try {
            return Long.parseLong(value.trim().replace("%", ""));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
