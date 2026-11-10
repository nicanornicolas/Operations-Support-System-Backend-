package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Track 1 (Phase 1C) — real RouterOS maintenance commands executed over an
 * already-connected {@link MikrotikClient}. These run inside the management-
 * authenticated branch of {@code NetworkRouterService.executeAction}, so
 * RBAC/audit stay intact. The caller (which owns the ThreadLocal connection)
 * is responsible for connect and disconnect; this service only issues commands.
 */
@Service
public class MikrotikMaintenanceActionService {

    private static final String TIME_ZONE = RouterTimeServers.TIME_ZONE;

    private final MikrotikClient mikrotikClient;

    @Value("${ztp.controller.tunnel-ip:10.8.0.1}")
    private String controllerTunnelIp;

    @Value("${radius.client.secret:${RADIUS_CLIENT_SECRET:${RADIUS_SHARED_SECRET:}}}")
    private String radiusSecret;

    @Value("${wireguard.tunnel.base-ip:${WIREGUARD_TUNNEL_BASE_IP:10.8.0.0/16}}")
    private String tunnelCidr;

    @Value("${hotspot.branding.base-url:${IBS_BRANDING_BASE:}}")
    private String brandingBaseUrl;

    public MikrotikMaintenanceActionService(MikrotikClient mikrotikClient) {
        this.mikrotikClient = mikrotikClient;
    }

    /**
     * DIAGNOSE — real telemetry: CPU/uptime, health, WAN latency, RADIUS state.
     */
    public Map<String, Object> diagnose() {
        Map<String, Object> details = new LinkedHashMap<>();

        List<Map<String, String>> resource = mikrotikClient.executeCommand("/system/resource/print");
        List<Map<String, String>> health = mikrotikClient.executeCommand("/system/health/print");
        List<Map<String, String>> ping = mikrotikClient.executeCommand(
                "/ping", "=address=8.8.8.8", "=count=3");
        List<Map<String, String>> radius = mikrotikClient.executeCommand("/radius/print");

        details.put("cpuLoad", attribute(resource, "cpu-load"));
        details.put("uptime", attribute(resource, "uptime"));
        java.math.BigDecimal healthTemperature = RouterOsReplies.temperature(health);
        if (healthTemperature != null) details.put("temperature", healthTemperature.toPlainString());
        details.put("wanPingLatency", attribute(ping, "avg-rtt"));
        details.put("packetLoss", attribute(ping, "packet-loss"));
        details.put("radiusStatus", radiusSummary(radius));
        details.put("status", statusOf(ping));
        return details;
    }

    /**
     * SYNC_ROUTER_TIME — clock to Africa/Nairobi + unicast NTP to {@link RouterTimeServers#SERVERS}.
     */
    public void syncRouterTime() {
        String script = """
                %s
                /system clock set time-zone-name="%s"
                """.formatted(RouterTimeServers.ROUTEROS_SCRIPT.stripTrailing(), TIME_ZONE);
        runScript(script);
    }

    /**
     * SYNC_HOTSPOT_FILES — RouterOS pulls branded files over HTTP (the vanilla
     * API client cannot upload). Requires the branding base URL to be set.
     */
    public void syncHotspotFiles(String companyCode) {
        syncHotspotFiles(companyCode, null);
    }

    /**
     * @param routerPageUrl address of this router's own signed login page; when null the
     *                      older per-company page (no signed router id) is fetched
     */
    public void syncHotspotFiles(String companyCode, String routerPageUrl) {
        if (routerPageUrl != null && !routerPageUrl.isBlank()) {
            // the page goes where the hotspot profile reads it from (flash/hotspot on routers with a flash folder)
            runScript(":local dir \"hotspot\"; "
                    + ":foreach profile in=[/ip hotspot profile find where name!=\"default\"] do={ "
                    + ":local configured [/ip hotspot profile get $profile html-directory]; "
                    + ":if ([:len $configured] > 0) do={ :set dir $configured } }; "
                    + "/tool fetch url=\"" + routerPageUrl + "\" dst-path=($dir . \"/login.html\")");
            return;
        }
        String base = brandingBaseUrl == null ? "" : brandingBaseUrl.trim();
        if (base.isBlank()) {
            throw new RuntimeException("No address is set for routers to download their login page from. "
                    + "Set HOTSPOT_BRANDING_BASE_URL (for example https://api.beesmartbedak.com) on the server.");
        }
        String company = (companyCode == null || companyCode.isBlank()) ? "default" : companyCode.trim();
        String url = base.replaceAll("/+$", "") + "/api/v1/hotspot/branding/" + company + "/login.html";
        runScript("/tool fetch mode=http url=\"" + url + "\" dst-path=hotspot/login.html");
    }

    /**
     * Reads back the login page after a sync: a failed fetch inside the script is not
     * reported over the API, so this is the only way to know the router got the page.
     * See {@link com.ikonex.ibs_api.networkdevice.portal.HotspotLoginPageCheck}.
     */
    public Map<String, Object> verifyLoginPage(Integer expectedBytes) {
        return com.ikonex.ibs_api.networkdevice.portal.HotspotLoginPageCheck.check(
                mikrotikClient::executeCommand, expectedBytes);
    }

    /**
     * REPROVISION — non-destructive reapply of the IBS baseline: RADIUS client
     * + CoA, service ACLs to the mesh, firewall input rules, NTP/timezone.
     * An existing RADIUS entry for the controller gets the current secret, so this is also
     * how a rotated RADIUS secret reaches a router.
     * The web service stays open to subscribers: the hotspot redirect is served by it, and
     * limiting it to the mesh takes every captive portal on the router down.
     * Customer ports on bridge-subscribers get split horizon (horizon=1): they reach the router
     * but not each other, as on routers linked by ZTP. Routers whose customer bridge has another
     * name are left as they are.
     * The RADIUS entry is switched off and on (clears a stuck "binding: Address not available"),
     * and a startup task does the same a minute after every restart.
     * Hotspot user profiles get idle-timeout=none and a 30-minute keepalive (see the setup script),
     * read through :parse so a router without a hotspot menu runs the rest. The router log keeps
     * 5000 lines, and hotspot lines get a rule of their own while the backend's API sign-ins
     * (system,account) stay out, so hotspot logout reasons are not pushed out within minutes.
     * Explicitly NO factory reset and no hotspot-user wipe.
     */
    public void reprovision() {
        String script = """
                :if ([:len [/radius find where address="%s"]] = 0) do={/radius add service=hotspot,ppp address="%s" secret="%s" authentication-port=1812 accounting-port=1813} else={/radius set [find where address="%s"] secret="%s"}
                /radius incoming set accept=yes port=3799
                /ip service set telnet disabled=yes
                /ip service set ftp disabled=yes
                /ip service set www address="" disabled=no
                /ip service set www-ssl disabled=yes
                /ip service set api-ssl disabled=yes
                /ip service set api address="%s" disabled=no
                /ip service set winbox address="%s" disabled=no
                :if ([:len [/ip firewall filter find where chain=input action=accept protocol=udp dst-port=13231]] = 0) do={/ip firewall filter add chain=input action=accept protocol=udp dst-port=13231}
                :if ([:len [/ip firewall filter find where chain=input action=accept protocol=udp dst-port=3799 src-address="%s"]] = 0) do={/ip firewall filter add chain=input action=accept protocol=udp dst-port=3799 src-address="%s"}
                :if ([:len [/ip firewall filter find where chain=input action=accept protocol=udp dst-port=161 src-address="%s"]] = 0) do={/ip firewall filter add chain=input action=accept protocol=udp dst-port=161 src-address="%s"}
                :if ([:len [/ip firewall filter find where chain=input action=accept protocol=tcp dst-port=8728 src-address="%s"]] = 0) do={/ip firewall filter add chain=input action=accept protocol=tcp dst-port=8728 src-address="%s"}
                %s
                /system clock set time-zone-name="%s"
                :do {/interface bridge port set [find where bridge="bridge-subscribers"] horizon=1} on-error={}
                :do { :local ibsKeepalive [:parse "/ip hotspot user profile set [find] idle-timeout=none keepalive-timeout=30m"]; $ibsKeepalive } on-error={}
                :do {/system logging action set [find name=memory] memory-lines=5000} on-error={}
                :do {/system logging set [find where action=memory and topics="info"] topics=info,!account,!hotspot} on-error={}
                :do {:if ([:len [/system logging find where action=memory and topics="hotspot"]] = 0) do={/system logging add topics=hotspot action=memory}} on-error={}
                :do {/radius disable [find where address="%s"]; :delay 2s; /radius enable [find where address="%s"]} on-error={}
                :do {/system scheduler remove [find name="ibs-radius-rearm"]} on-error={}
                /system scheduler add name="ibs-radius-rearm" start-time=startup interval=0 comment="IBS: re-arm RADIUS once the tunnel is up" on-event=":delay 60s; /radius disable [find where address=\\\"%s\\\"]; :delay 2s; /radius enable [find where address=\\\"%s\\\"]"
                """.formatted(
                controllerTunnelIp, controllerTunnelIp, quote(radiusSecret),
                controllerTunnelIp, quote(radiusSecret),
                tunnelCidr, tunnelCidr,
                controllerTunnelIp, controllerTunnelIp,
                controllerTunnelIp, controllerTunnelIp,
                controllerTunnelIp, controllerTunnelIp,
                RouterTimeServers.ROUTEROS_SCRIPT.stripTrailing(), TIME_ZONE,
                controllerTunnelIp, controllerTunnelIp, controllerTunnelIp, controllerTunnelIp);
        runScript(script);
    }

    private void runScript(String source) {
        String name = "ibs-maint-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            mikrotikClient.executeCommand("/system/script/add", "=name=" + name, "=source=" + source);
            mikrotikClient.executeCommand("/system/script/run", "=number=" + name);
        } finally {
            try {
                mikrotikClient.executeCommand("/system/script/remove", "=numbers=" + name);
            } catch (Exception ignored) {
            }
        }
    }

    private static String attribute(List<Map<String, String>> sentences, String key) {
        if (sentences == null) return null;
        for (Map<String, String> sentence : sentences) {
            if ("!re".equals(sentence.get("type")) && sentence.get(key) != null) {
                String value = sentence.get(key);
                return value.isBlank() ? null : value;
            }
        }
        return null;
    }

    private static String radiusSummary(List<Map<String, String>> radius) {
        if (radius == null || radius.isEmpty()) return "NOT_CONFIGURED";
        StringBuilder summary = new StringBuilder();
        for (Map<String, String> sentence : radius) {
            if (!"!re".equals(sentence.get("type"))) continue;
            if (!summary.isEmpty()) summary.append(", ");
            String address = sentence.get("address");
            String status = sentence.get("status");
            String service = sentence.get("service");
            StringBuilder entry = new StringBuilder();
            if (address != null) entry.append(address);
            if (service != null) entry.append("(").append(service).append(")");
            if (status != null) entry.append(status.isEmpty() ? "" : ":" + status);
            summary.append(entry.isEmpty() ? "configured" : entry);
        }
        return summary.isEmpty() ? "NOT_CONFIGURED" : summary.toString();
    }

    private static String statusOf(List<Map<String, String>> ping) {
        String loss = attribute(ping, "packet-loss");
        if (loss == null) return "UNKNOWN";
        if ("0%".equals(loss)) return "OK";
        if ("100%".equals(loss)) return "WAN_DOWN";
        return "DEGRADED";
    }

    private static String quote(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}