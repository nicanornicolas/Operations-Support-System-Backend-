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
 *   <li>uplink: the interface its active default route (main table) leaves by;</li>
 *   <li>the ZTP list "ibs-wan", to tell whether it holds that interface;</li>
 *   <li>internet: {@link #PING_COUNT} pings to 1.1.1.1 (8.8.8.8 if all are lost), loss, average and jitter;</li>
 *   <li>WAN traffic: current bit rate on the uplink interface (on the "ibs-wan" list when the route names none).</li>
 * </ul>
 * Each part that cannot be read stays null and is named in {@link Reading#notes()}; a router whose
 * API user may not ping (no "test" policy) still gets the rest.
 */
public final class RouterUplinkProbe {

    static final String WAN_LIST = "ibs-wan";
    static final String[] PING_TARGETS = {"1.1.1.1", "8.8.8.8"};
    /** 10 pings 200 ms apart: about 2 s per router, enough to see loss of a few percent over a window. */
    static final int PING_COUNT = 10;
    static final String PING_INTERVAL = "200ms";
    private static final Pattern DURATION_PART = Pattern.compile("(\\d+(?:\\.\\d+)?)(ms|us|s|m|h)");
    private static final Pattern REACHABLE_VIA = Pattern.compile("reachable via\\s+(\\S+)");
    private static final Pattern ADDRESS = Pattern.compile("^(\\d{1,3}(\\.\\d{1,3}){3}|[0-9a-fA-F:]*:[0-9a-fA-F:.]*)$");

    public record Reading(UplinkVerdict.RouterView view, List<String> notes) {
    }

    private RouterUplinkProbe() {
    }

    public static Reading read(MikrotikConnection conn) {
        List<String> notes = new ArrayList<>();
        Boolean defaultRoute = null;
        String uplink = null;
        Boolean wanRunning = null;
        Long rx = null;
        Long tx = null;

        try {
            List<Map<String, String>> routes = records(conn.executeCommand("/ip/route/print", "?dst-address=0.0.0.0/0"));
            defaultRoute = hasActiveDefaultRoute(routes);
            uplink = uplinkInterface(routes);
        } catch (Exception e) {
            notes.add("route: " + e.getMessage());
        }

        List<String> wan = null;
        try {
            wan = records(conn.executeCommand("/interface/list/member/print", "?list=" + WAN_LIST)).stream()
                    .map(r -> r.get("interface")).filter(n -> n != null && !n.isBlank()).toList();
            if (wan.isEmpty()) {
                notes.add("no " + WAN_LIST + " interface list on this router");
            }
        } catch (Exception e) {
            notes.add("wan: " + e.getMessage());
        }

        // the port the route really leaves by; the list only when the route names none
        List<String> measure = uplink != null ? List.of(uplink) : wan == null ? List.of() : wan;
        if (!measure.isEmpty()) {
            try {
                wanRunning = anyRunning(records(conn.executeCommand("/interface/print")), measure);
            } catch (Exception e) {
                notes.add("interfaces: " + e.getMessage());
            }
        }

        PingResult ping = ping(conn, notes);

        if (!measure.isEmpty()) {
            try {
                long sumRx = 0;
                long sumTx = 0;
                for (Map<String, String> row : records(conn.executeCommand("/interface/monitor-traffic",
                        "=interface=" + String.join(",", measure), "=once="))) {
                    sumRx += parseLong(row.get("rx-bits-per-second"));
                    sumTx += parseLong(row.get("tx-bits-per-second"));
                }
                rx = sumRx;
                tx = sumTx;
            } catch (Exception e) {
                notes.add("traffic: " + e.getMessage());
            }
        }
        return new Reading(new UplinkVerdict.RouterView(defaultRoute, wanRunning, ping.lossPct(), ping.avgMs(), rx, tx,
                uplink, wan, ping.sent(), ping.jitterMs()), notes);
    }

    /**
     * {@link #PING_COUNT} pings to the first target; the next target, only when every one was lost,
     * gets 3 (a line that lost 10 of 10 is down, and the check must stay short). A router that
     * refuses the interval argument is pinged the old way (3 at the default 1 s); a refused ping
     * (no "test" policy) is refused for every target.
     */
    private static PingResult ping(MikrotikConnection conn, List<String> notes) {
        PingResult result = PingResult.NONE;
        boolean first = true;
        for (String target : PING_TARGETS) {
            try {
                List<Map<String, String>> replies;
                try {
                    replies = first
                            ? conn.executeCommand("/ping", "=address=" + target, "=count=" + PING_COUNT,
                                    "=interval=" + PING_INTERVAL)
                            : conn.executeCommand("/ping", "=address=" + target, "=count=3");
                } catch (Exception e) {
                    replies = conn.executeCommand("/ping", "=address=" + target, "=count=3");
                }
                first = false;
                result = parsePing(records(replies));
                if (result.lossPct() == null || result.lossPct() < 100) {
                    break;
                }
            } catch (Exception e) {
                notes.add("ping " + target + ": " + e.getMessage());
                break;
            }
        }
        return result;
    }

    static boolean hasActiveDefaultRoute(List<Map<String, String>> routes) {
        return routes.stream().anyMatch(r -> "0.0.0.0/0".equals(r.get("dst-address"))
                && "true".equals(r.get("active")) && !"true".equals(r.get("disabled")));
    }

    /**
     * The interface the router's internet leaves by: the first active default route of the main
     * table that names one. Policy routes (another routing table, or a RouterOS 6 routing mark)
     * carry particular traffic, not the site's line.
     */
    static String uplinkInterface(List<Map<String, String>> routes) {
        for (Map<String, String> r : routes) {
            if (!"0.0.0.0/0".equals(r.get("dst-address")) || !"true".equals(r.get("active"))
                    || "true".equals(r.get("disabled"))) continue;
            String table = r.get("routing-table");
            if ((table != null && !"main".equals(table)) || r.get("routing-mark") != null) continue;
            String name = routeInterface(r);
            if (name != null) return name;
        }
        return null;
    }

    /**
     * The interface one route leaves by. RouterOS 7 names it after the "%" of {@code immediate-gw}
     * ("102.215.79.140%INTERNET_VLAN_2755"), or the gateway is the interface itself (a PPPoE or LTE
     * client: "pppoe-out1"); RouterOS 6 writes "... reachable via ether2" in {@code gateway-status}.
     * Null when the route names only an address.
     */
    static String routeInterface(Map<String, String> route) {
        String immediate = afterPercent(route.get("immediate-gw"));
        if (immediate != null && !ADDRESS.matcher(immediate).matches()) return immediate;
        String status = route.get("gateway-status");
        if (status != null) {
            Matcher m = REACHABLE_VIA.matcher(status);
            if (m.find()) return m.group(1).replaceAll(",$", "");
        }
        String gateway = afterPercent(route.get("gateway"));
        if (gateway != null && !ADDRESS.matcher(gateway).matches()) return gateway;
        return null;
    }

    private static String afterPercent(String value) {
        if (value == null || value.isBlank()) return null;
        int pct = value.indexOf('%');
        String name = (pct >= 0 ? value.substring(pct + 1) : value).trim();
        return name.isEmpty() ? null : name;
    }

    static boolean anyRunning(List<Map<String, String>> interfaces, List<String> names) {
        return interfaces.stream().anyMatch(i -> names.contains(i.get("name"))
                && "true".equals(i.get("running")) && !"true".equals(i.get("disabled")));
    }

    /**
     * @param sent     pings sent; null when not known
     * @param jitterMs mean difference between consecutive replies' round trips
     */
    record PingResult(Integer lossPct, Integer avgMs, Integer sent, Integer jitterMs) {
        static final PingResult NONE = new PingResult(null, null, null, null);
    }

    /**
     * RouterOS answers /ping with one record per probe; each carries the running totals (sent,
     * received, packet-loss, avg-rtt), so the last one has the burst's. A reply has its own
     * {@code time}; a lost probe has {@code status=timeout} instead. avg-rtt is a RouterOS duration
     * such as "23ms", "23ms456us" or "1s200ms"; it is absent when nothing came back.
     */
    static PingResult parsePing(List<Map<String, String>> replies) {
        if (replies.isEmpty()) {
            return PingResult.NONE;
        }
        Map<String, String> last = replies.get(replies.size() - 1);
        Integer loss = null;
        Integer sent = last.get("sent") == null ? null : (int) parseLong(last.get("sent"));
        String lossText = last.get("packet-loss");
        if (lossText != null) {
            loss = (int) parseLong(lossText);
        } else if (sent != null && last.get("received") != null) {
            long received = parseLong(last.get("received"));
            loss = sent == 0 ? null : (int) ((sent - received) * 100 / sent);
        }
        Integer avg = durationMillis(last.get("avg-rtt"));

        List<Double> times = new ArrayList<>();
        for (Map<String, String> row : replies) {
            if (row.get("status") != null) continue;
            Double t = durationExact(row.get("time"));
            if (t != null) times.add(t);
        }
        Integer jitter = null;
        if (times.size() > 1) {
            double diff = 0;
            for (int i = 1; i < times.size(); i++) diff += Math.abs(times.get(i) - times.get(i - 1));
            jitter = (int) Math.round(diff / (times.size() - 1));
        }
        return new PingResult(loss, avg, sent, jitter);
    }

    /** "1s200ms" = 1200, "23ms456us" = 23, "800us" = 0; null when absent or unreadable. */
    static Integer durationMillis(String text) {
        Double millis = durationExact(text);
        return millis == null ? null : (int) Math.floor(millis);
    }

    private static Double durationExact(String text) {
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
        return any ? millis : null;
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
