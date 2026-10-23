package com.ikonex.ibs_api.network.lanwatch;

import com.ikonex.ibs_api.config.SchedulingConfig;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;
import com.ikonex.ibs_api.networkdevice.service.RouterTimeServers;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every few minutes, asks each MikroTik what is on its customer network and records it:
 * devices holding an address the router did not give out, unauthorised DHCP servers, and
 * the access points behind it. See {@link LanScanAnalyser} for the rules.
 * <p>
 * It reads only, with one exception: the router finds DHCP servers through an entry under
 * /ip dhcp-server alert, and when a hotspot interface has none, one is added
 * (lan-watch.manage-dhcp-alert, on by default). The entry changes nothing for customers; it
 * makes the router listen for other DHCP servers and write a log line when it hears one.
 * <p>
 * A router without a hotspot is skipped and gets no record.
 * <p>
 * The same visit reads the router's clock ({@link RouterClock}). A clock further off than
 * lan-watch.clock-tolerance-seconds is set to ours, and when its NTP client is not
 * synchronised, the client is pointed at {@link RouterTimeServers#SERVERS} (lan-watch.fix-router-clock,
 * on by default). This applies to routers without a hotspot too: PPPoE sessions take their
 * times from the router's clock as well.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LanWatchScanner {

    /**
     * MAC prefixes of access-point makers in use on our sites. All of these are Tenda and all
     * were seen on ADRINOLD-WESTLANDS on 2026-10-13. Extend with lan-watch.access-point-vendors.
     */
    static final String DEFAULT_VENDORS = "04:95:E6=Tenda,08:40:F3=Tenda,B4:0F:3B=Tenda,C8:3A:35=Tenda,"
            + "CC:2D:21=Tenda,50:0F:F5=Tenda,58:D9:D5=Tenda,E8:65:D4=Tenda";

    private static final int ROUTER_TIMEOUT_MS = 8_000;
    private static final int KEEP_DAYS = 30;

    private final NetworkRouterRepository routerRepository;
    private final MikrotikClientManager clientManager;
    private final TenantRunner tenantRunner;
    private final LanWatchStore store;

    @Value("${lan-watch.enabled:${LAN_WATCH_ENABLED:true}}")
    private boolean enabled;

    @Value("${lan-watch.manage-dhcp-alert:${LAN_WATCH_MANAGE_DHCP_ALERT:true}}")
    private boolean manageDhcpAlert;

    @Value("${lan-watch.access-point-vendors:${LAN_WATCH_ACCESS_POINT_VENDORS:}}")
    private String extraVendors;

    @Value("${lan-watch.fix-router-clock:${LAN_WATCH_FIX_ROUTER_CLOCK:true}}")
    private boolean fixRouterClock;

    @Value("${lan-watch.clock-tolerance-seconds:${LAN_WATCH_CLOCK_TOLERANCE_SECONDS:120}}")
    private int clockToleranceSeconds;

    @Scheduled(scheduler = SchedulingConfig.ROUTER_IO_SCHEDULER, fixedDelayString = "${lan-watch.interval-ms:120000}", initialDelayString = "${lan-watch.initial-delay-ms:75000}")
    public void run() {
        if (!enabled) {
            return;
        }
        List<NetworkRouter> routers = routerRepository.findAll().stream()
                .filter(r -> r.getRouterPassword() != null && !r.getRouterPassword().isBlank())
                .filter(r -> "AUTHENTICATED".equalsIgnoreCase(r.getAuthenticationStatus()))
                .filter(r -> !"RETIRED".equalsIgnoreCase(r.getNodeStatus()))
                .toList();
        tenantRunner.forEachByCompany("job:lan-watch", routers, NetworkRouter::getCompanyId, this::scan);
    }

    void scan(NetworkRouter router) {
        String ip = router.getVpnIp() != null ? router.getVpnIp() : router.getIpAddress();
        int port = router.getApiPort() != null ? router.getApiPort() : 8728;
        LanScanAnalyser.Result result;
        RadiusReading radius;
        ClockCheck clock;
        try (MikrotikConnection conn = clientManager.openConnectionWithTimeout(
                ip, port, router.getRouterUsername(), router.getRouterPassword(), ROUTER_TIMEOUT_MS)) {
            clock = checkClock(conn, router);
            List<Map<String, String>> hotspots = records(conn.executeCommand("/ip/hotspot/print"));
            if (hotspots.isEmpty()) {
                return;
            }
            List<Map<String, String>> alerts = records(conn.executeCommand("/ip/dhcp-server/alert/print"));
            Map<String, String> vendors = LanScanAnalyser.parseVendors(DEFAULT_VENDORS + "," + extraVendors);
            result = LanScanAnalyser.analyse(new LanScanAnalyser.RouterReplies(
                    hotspots,
                    records(conn.executeCommand("/ip/address/print")),
                    records(conn.executeCommand("/ip/hotspot/host/print")),
                    records(conn.executeCommand("/interface/bridge/host/print")),
                    alerts,
                    optional(conn, "/ppp/active/print"),
                    optional(conn, "/ip/hotspot/active/print")), vendors);
            radius = readRadius(conn);
            if (manageDhcpAlert) {
                ensureDhcpAlerts(conn, router, result.hotspotInterfaces(), alerts);
            }
        } catch (IOException | RuntimeException ex) {
            // the router could not be read: say so, never record zeros
            log.debug("[LAN-WATCH] {} could not be read: {}", router.getName(), ex.getMessage());
            try {
                store.recordFailure(router.getIdxno(), router.getCompanyId(), ex.getMessage());
            } catch (RuntimeException ignored) {
                // nothing more to do; the next run records again
            }
            return;
        }

        try {
            Integer before = store.previousRogueCount(router.getIdxno());
            store.recordScan(router.getIdxno(), router.getCompanyId(), result, radius.counters(), radius.note(), clock);
            store.prune(router.getIdxno(), KEEP_DAYS);
            int rogue = result.rogueDhcpServers().size();
            if (rogue > 0 && (before == null || before == 0)) {
                log.error("[LAN-WATCH] ALARM {} ({}): {} unauthorised DHCP server(s) on the customer network: {}",
                        router.getName(), router.getCompanyId(), rogue, result.rogueDhcpServers());
            } else if (rogue == 0 && before != null && before > 0) {
                log.warn("[LAN-WATCH] {} ({}): no unauthorised DHCP server any more", router.getName(), router.getCompanyId());
            }
        } catch (RuntimeException ex) {
            log.warn("[LAN-WATCH] could not record the check of {}: {}", router.getName(), ex.getMessage());
        }
    }

    /** Adds the DHCP alert entry on hotspot interfaces that have none; existing entries are left as they are. */
    private void ensureDhcpAlerts(MikrotikConnection conn, NetworkRouter router, Set<String> interfaces,
                                  List<Map<String, String>> alerts) {
        for (String name : interfaces) {
            if (alerts.stream().anyMatch(alert -> name.equals(alert.get("interface")))) {
                continue;
            }
            try {
                List<Map<String, String>> found = records(conn.executeCommand("/interface/print", "?name=" + name));
                String mac = found.isEmpty() ? null : LanScanAnalyser.normaliseMac(found.get(0).get("mac-address"));
                if (mac == null) {
                    continue;
                }
                conn.executeCommand("/ip/dhcp-server/alert/add", "=interface=" + name, "=valid-server=" + mac,
                        "=alert-timeout=10m", "=disabled=no", "=comment=IBS: watch for unauthorised DHCP servers");
                log.info("[LAN-WATCH] {}: DHCP alert added on {}", router.getName(), name);
            } catch (IOException | RuntimeException ex) {
                log.warn("[LAN-WATCH] {}: DHCP alert could not be added on {}: {}", router.getName(), name, ex.getMessage());
            }
        }
    }

    record RadiusReading(RadiusHealth.Counters counters, String note) {
    }

    /**
     * @param offsetSeconds router minus our time as found, before any correction; null when unreadable
     * @param ntpStatus     see {@link RouterClock#ntpStatus}
     * @param corrected     true when this check set the router's clock
     */
    record ClockCheck(Integer offsetSeconds, String ntpStatus, boolean corrected) {
        static final ClockCheck UNKNOWN = new ClockCheck(null, null, false);
    }

    /** Reads the clock and NTP client, and puts a wrong clock right. Never fails the check. */
    ClockCheck checkClock(MikrotikConnection conn, NetworkRouter router) {
        Map<String, String> clockReply = first(optional(conn, "/system/clock/print"));
        Map<String, String> ntpReply = first(optional(conn, "/system/ntp/client/print"));
        RouterClock.Reading reading = RouterClock.read(clockReply, Instant.now());
        String ntp = RouterClock.ntpStatus(ntpReply);
        if (reading == null) {
            return new ClockCheck(null, ntp, false);
        }
        if (!fixRouterClock || !RouterClock.wrong(reading, clockToleranceSeconds)) {
            return new ClockCheck(reading.offsetSeconds(), ntp, false);
        }
        boolean corrected = false;
        try {
            conn.executeCommand("/system/clock/set", RouterClock.setCommandParams(reading, Instant.now()));
            corrected = true;
            log.warn("[LAN-WATCH] {} ({}): clock was {} (NTP {}); set to the server's time",
                    router.getName(), router.getCompanyId(), RouterClock.describe(reading.offsetSeconds()), ntp);
        } catch (IOException | RuntimeException ex) {
            log.warn("[LAN-WATCH] {}: clock is {} and could not be set: {}",
                    router.getName(), RouterClock.describe(reading.offsetSeconds()), ex.getMessage());
        }
        if (!RouterClock.synchronised(ntp)) {
            pointNtpAtTimeServers(conn, router);
        }
        return new ClockCheck(reading.offsetSeconds(), ntp, corrected);
    }

    /** NTP client on, with our time servers: RouterOS 7 has a server list, RouterOS 6 two fields. */
    private static void pointNtpAtTimeServers(MikrotikConnection conn, NetworkRouter router) {
        try {
            List<Map<String, String>> servers;
            try {
                servers = records(conn.executeCommand("/system/ntp/client/servers/print"));
            } catch (IOException | RuntimeException noList) {
                conn.executeCommand("/system/ntp/client/set", "=enabled=yes",
                        "=primary-ntp=" + RouterTimeServers.SERVERS.get(0),
                        "=secondary-ntp=" + RouterTimeServers.SERVERS.get(1));
                log.warn("[LAN-WATCH] {}: NTP client pointed at {}", router.getName(), RouterTimeServers.SERVERS.subList(0, 2));
                return;
            }
            for (Map<String, String> server : servers) {
                String id = server.get(".id");
                if (id != null) {
                    conn.executeCommand("/system/ntp/client/servers/remove", "=.id=" + id);
                }
            }
            for (String address : RouterTimeServers.SERVERS) {
                conn.executeCommand("/system/ntp/client/servers/add", "=address=" + address);
            }
            conn.executeCommand("/system/ntp/client/set", "=enabled=yes", "=mode=unicast");
            log.warn("[LAN-WATCH] {}: NTP client pointed at {}", router.getName(), RouterTimeServers.SERVERS);
        } catch (IOException | RuntimeException ex) {
            log.warn("[LAN-WATCH] {}: NTP client could not be set: {}", router.getName(), ex.getMessage());
        }
    }

    private static Map<String, String> first(List<Map<String, String>> records) {
        return records.isEmpty() ? null : records.get(0);
    }

    /**
     * The router's own RADIUS counters for the entries that serve the hotspot, added up.
     * Never fails the check: counters that cannot be read are recorded as unknown.
     */
    private static RadiusReading readRadius(MikrotikConnection conn) {
        List<Map<String, String>> entries = optional(conn, "/radius/print").stream()
                .filter(e -> !"true".equals(e.get("disabled")))
                .filter(e -> e.getOrDefault("service", "").contains("hotspot"))
                .toList();
        if (entries.isEmpty()) {
            return new RadiusReading(null, RadiusHealth.NO_RADIUS_ENTRY);
        }
        long requests = 0, accepts = 0, rejects = 0, timeouts = 0, badReplies = 0;
        boolean read = false;
        String note = null;
        for (Map<String, String> entry : entries) {
            String status = entry.get("status");
            if (status != null && !status.isBlank()) {
                note = status.trim();
            }
            String id = entry.get(".id");
            if (id == null) {
                continue;
            }
            List<Map<String, String>> monitor = optional(conn, "/radius/monitor", "=numbers=" + id, "=once=");
            if (monitor.isEmpty()) {
                monitor = optional(conn, "/radius/monitor", "=.id=" + id, "=once=");
            }
            if (monitor.isEmpty()) {
                continue;
            }
            Map<String, String> m = monitor.get(0);
            requests += number(m.get("requests"));
            accepts += number(m.get("accepts"));
            rejects += number(m.get("rejects"));
            timeouts += number(m.get("timeouts"));
            badReplies += number(m.get("bad-replies"));
            read = true;
        }
        return new RadiusReading(read ? new RadiusHealth.Counters(requests, accepts, rejects, timeouts, badReplies) : null, note);
    }

    private static long number(String value) {
        try {
            return value == null ? 0 : Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static List<Map<String, String>> optional(MikrotikConnection conn, String command, String... params) {
        try {
            return records(conn.executeCommand(command, params));
        } catch (IOException | RuntimeException ex) {
            return List.of();
        }
    }

    private static List<Map<String, String>> records(List<Map<String, String>> reply) {
        return reply.stream().filter(RouterOsReplies::isRecord).toList();
    }
}
