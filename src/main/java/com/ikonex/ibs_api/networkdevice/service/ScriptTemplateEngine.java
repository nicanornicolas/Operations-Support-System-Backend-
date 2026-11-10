    /*
     * Hotspot user profiles (every RADIUS login uses one): idle-timeout=none, keepalive-timeout=30m.
     * With the RouterOS default of 2m, a signed-in phone whose Wi-Fi slept with the screen off was
     * signed out (Lost-Service, 57% of hotspot logouts in the week to 10 Nov 2026).
     * - 30m, not 1d: keepalive stays under the 1h DHCP lease, so a sleeping phone keeps its address;
     *   a 1d keepalive would need 1d leases, and the 245-address pool runs out on a busy site where
     *   phones show a new private MAC. A phone back after longer is signed in again by MAC login.
     * - A device that left holds its login (and with shared-users=1, its voucher code) for at most
     *   30 minutes, and live screens stop showing it as online after that.
     * - login-by keeps "mac": TVs and the automatic sign-in after payment depend on it. No
     *   mac-cookie: it would let a device sign back in with a code moved to another device.
     * Paid time ends at a fixed time in RADIUS, so the longer wait gives away nothing.
     */
package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.util.RouterOsVersion;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ScriptTemplateEngine {
    @Value("${jwt.secret:}") private String jwtSecret;
    @Value("${radius.client.secret:${RADIUS_CLIENT_SECRET:${RADIUS_SHARED_SECRET:${RADIUS_NAS_SECRET:}}}}") private String radiusSecret;
    @Value("${wireguard.server.public-key:${WIREGUARD_SERVER_PUBLIC_KEY:}}") private String serverPublicKey;
    @Value("${wireguard.server.endpoint:${WIREGUARD_SERVER_ENDPOINT:}}") private String serverEndpoint;
    @Value("${wireguard.tunnel.base-ip:${WIREGUARD_TUNNEL_BASE_IP:10.8.0.0/16}}") private String tunnelCidr;
    @Value("${ztp.controller.tunnel-ip:10.8.0.1}") private String controllerTunnelIp;
    @Value("${ztp.hotspot.network-prefix:10.50.50}") private String hotspotPrefix = "10.50.50";
    @Value("${ztp.pppoe.network-prefix:10.10.10}") private String pppoePrefix = "10.10.10";
    @Value("${ztp.walled-garden.cidrs:196.201.212.0/24,196.201.213.0/24,196.201.214.0/24,196.201.215.0/24}")
    private String walledGardenCidrs = "196.201.212.0/24,196.201.213.0/24,196.201.214.0/24,196.201.215.0/24";

    public String generateBootstrapJwt(Long deviceId, String companyId, String tokenId, LocalDateTime expiresAt) {
        Key key = signingKey();
        return Jwts.builder().setId(tokenId).claim("deviceId", deviceId).claim("companyId", companyId)
                .claim("purpose", "ZTP_BOOTSTRAP").setIssuedAt(new Date())
                .setExpiration(Date.from(expiresAt.atZone(ZoneId.of("Africa/Nairobi")).toInstant()))
                .signWith(key, SignatureAlgorithm.HS256).compact();
    }

    public Claims parseBootstrapJwt(String token) {
        Claims claims = Jwts.parserBuilder().setSigningKey(signingKey()).build().parseClaimsJws(token).getBody();
        if (!"ZTP_BOOTSTRAP".equals(claims.get("purpose", String.class))) throw new IllegalArgumentException("Wrong token purpose");
        return claims;
    }

    public String renderErrorScript() {
        return renderErrorScript("REJECTED", "Request a new provisioning command.");
    }

    /**
     * What a router is served instead of its script. The code and the advice end up in the
     * router's log, where the technician reads them; they say nothing about the server.
     */
    public String renderErrorScript(String code, String advice) {
        return ":log error \"IBS ZTP bootstrap rejected (" + q(code) + "). " + q(advice) + "\";";
    }

    /** Everything that differs from one router to the next. */
    /**
     * Everything that differs from one router to the next. {@code expectedUplink} is a check, not an
     * instruction: null means "use what the router fetched the script over". {@code downlinkInterfaces}
     * are ports that hand the internet on to another router; empty for none.
     */
    public record ScriptParameters(String identity, String apiUsername, String apiPassword, String snmpCommunity,
                                   String wireguardPrivateKey, String vpnIp, String expectedUplink,
                                   boolean hotspot, boolean pppoe, List<String> portalHosts,
                                   String loginPageUrl, String completionUrl, boolean checkCertificate,
                                   List<String> downlinkInterfaces) {
        public ScriptParameters {
            downlinkInterfaces = downlinkInterfaces == null ? List.of() : List.copyOf(downlinkInterfaces);
        }
    }

    /**
     * The full router configuration: management overlay, one flat subscriber bridge over every
     * port except the WAN port, hotspot and PPPoE on that bridge, RADIUS and the firewall.
     * Subscriber routers are cascaded LAN-to-WAN and dial PPPoE through each other, so the
     * access side carries no VLAN tags. Every removal is guarded: a missing or dynamic item
     * must not stop the import half-way.
     */
    public String compile(ScriptParameters p) {
        validateProvisioningConfiguration();
        String certificate = p.checkCertificate() ? "yes" : "no";
        Map<String, String> values = new LinkedHashMap<>();
        values.put("identity", q(p.identity()));
        values.put("apiUser", q(p.apiUsername()));
        values.put("apiPassword", q(p.apiPassword()));
        values.put("community", q(p.snmpCommunity()));
        values.put("privateKey", q(p.wireguardPrivateKey()));
        values.put("vpnIp", q(p.vpnIp()));
        values.put("vpnAddress", q(p.vpnIp()) + tunnelCidr.substring(tunnelCidr.indexOf('/')));
        values.put("tunnelCidr", tunnelCidr);
        values.put("controller", controllerTunnelIp);
        values.put("timeServers", RouterTimeServers.ROUTEROS_SCRIPT.stripTrailing());
        values.put("serverKey", serverPublicKey);
        values.put("endpointHost", endpointHost());
        values.put("endpointPort", endpointPort());
        values.put("radiusSecret", q(radiusSecret));
        values.put("wanExpected", q(p.expectedUplink() == null ? "" : p.expectedUplink().trim()));
        values.put("downlinks", q(String.join(",", p.downlinkInterfaces())));
        values.put("hs", hotspotPrefix);
        values.put("ppp", pppoePrefix);
        values.put("certificate", certificate);
        values.put("loginPageUrl", q(p.loginPageUrl()));
        values.put("completionUrl", q(p.completionUrl()));
        // a router whose RouterOS has no hotspot says so, and the server records its hotspot as off
        values.put("reportNoHotspot", p.hotspot()
                ? ":if (!$ibsHasHotspot) do={ :set ibsReport ($ibsReport . \"&hotspot=none\") }\n" : "");

        StringBuilder script = new StringBuilder(BASE);
        script.append(downlinkSection(p.vpnIp(), p.downlinkInterfaces()));
        if (p.hotspot()) {
            // The hotspot lines run only where this RouterOS has a hotspot (see whereHotspot). The
            // subscriber network (gateway address, pool, DHCP) is built either way, after the old
            // hotspot that uses the pool is gone.
            script.append(HOTSPOT_PROBE);
            script.append(whereHotspot(fill(HOTSPOT_TEARDOWN, values)));
            script.append(SUBSCRIBER_NETWORK);
            StringBuilder hotspot = new StringBuilder(HOTSPOT);
            for (String host : p.portalHosts()) {
                String h = q(host);
                hotspot.append("/ip hotspot walled-garden add dst-host=\"*").append(h).append("*\" comment=\"IBS portal\"\n");
                hotspot.append("/ip hotspot walled-garden ip add action=accept dst-host=\"").append(h).append("\" comment=\"IBS portal\"\n");
            }
            for (String host : WALLED_GARDEN_HOSTS) {
                hotspot.append("/ip hotspot walled-garden add dst-host=\"").append(host).append("\" comment=\"IBS payment\"\n");
            }
            if (endpointHost().matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) {
                hotspot.append("/ip hotspot walled-garden ip add action=accept dst-address=").append(endpointHost()).append(" comment=\"IBS server\"\n");
            }
            for (String cidr : walledGardenCidrs.split(",")) {
                if (cidr.trim().matches("^\\d{1,3}(\\.\\d{1,3}){3}(/\\d{1,2})?$")) {
                    hotspot.append("/ip hotspot walled-garden ip add action=accept dst-address=").append(cidr.trim()).append(" comment=\"IBS payment\"\n");
                }
            }
            script.append(whereHotspot(fill(hotspot.toString(), values)));
        }
        if (p.pppoe()) {
            script.append(PPPOE);
        }
        script.append(RADIUS_AND_FIREWALL);
        if (p.hotspot()) {
            script.append(p.loginPageUrl() == null || p.loginPageUrl().isBlank()
                    ? ":log warning \"IBS ZTP: no hotspot login page was issued; sync hotspot files from the dashboard\"\n"
                    : whereHotspot(fill(LOGIN_PAGE, values)));
        }
        script.append(FINISH);
        return fill(script.toString(), values);
    }

    private static String fill(String text, Map<String, String> values) {
        String rendered = text;
        for (Map.Entry<String, String> value : values.entrySet()) {
            rendered = rendered.replace("{{" + value.getKey() + "}}", value.getValue());
        }
        return rendered;
    }

    /**
     * Runs a piece of hotspot configuration only where this RouterOS has a hotspot. Some RouterOS 7
     * builds for small routers (hAP lite RB941, smips) have no /ip hotspot menu, and a hotspot line
     * written straight into the file is refused as the line is read, before any on-error can catch
     * it: the import stopped there, before PPPoE, RADIUS, the firewall and the completion report
     * (seen 2026-11-03, RouterOS 7.20.8). Here the lines are compiled on the router with :parse only
     * after the probe found the menu. The piece cannot see the script's other :local variables.
     */
    static String whereHotspot(String body) {
        // comments stay readable above the block; only commands go into the parsed text
        StringBuilder comments = new StringBuilder();
        StringBuilder commands = new StringBuilder();
        for (String line : body.replace("\r", "").split("\n")) {
            if (line.isBlank()) continue;
            (line.trim().startsWith("#") ? comments : commands).append(line).append('\n');
        }
        String escaped = commands.toString().replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
                .replace("\n", "\\n");
        return "\n" + comments
                + ":if ($ibsHasHotspot) do={\n"
                + "    :local ibsSection [:parse \"" + escaped + "\"]\n"
                + "    $ibsSection\n"
                + "}\n";
    }

    private static final List<String> WALLED_GARDEN_HOSTS = List.of("*.safaricom.co.ke", "*.safaricom.com");

    private static final String BASE = """
# IBS zero-touch provisioning. Replaces the matching RouterOS configuration.
# Written for RouterOS 7. Stop before changing anything on an older router: RouterOS 6 has no
# WireGuard and the import would end half-way with the router cut off. The server refuses versions
# before 7.14 when the router reports its version with the fetch; this is the backstop.
:do {
    :local ibsVersion [/system resource get version]
    :if ([:tonum [:pick $ibsVersion 0 [:find $ibsVersion "."]]] < 7) do={
        :log error ("IBS ZTP bootstrap rejected (ROUTEROS_TOO_OLD). This router runs RouterOS " . $ibsVersion . ". Upgrade it to RouterOS 7.14 or later, reboot, then paste the same command again.")
        :error "IBS ZTP: RouterOS 7 is required"
    }
}
:log info "IBS ZTP: starting"

# 0. The uplink: whatever this router fetched the script over. Nothing is changed in this section;
#    if the uplink cannot be worked out the script stops here and the router is left as it was,
#    and the same command can be run again once it is fixed.
:local wanExpected "{{wanExpected}}"
:local downKeep [:toarray "{{downlinks}}"]
:local wanKeep [:toarray ""]
:local stop do={ :log error ("IBS ZTP: stopped, nothing was changed. " . $1); :error "IBS ZTP stopped" }

:local defaults [/ip route find where dst-address="0.0.0.0/0" && active && routing-table="main"]
:if ([:len $defaults] = 0) do={ $stop "No working internet route. Make the internet work first, then run the same command again." }

:foreach r in=$defaults do={
    :local gw [:tostr [/ip route get $r immediate-gw]]
    :local cut [:find $gw "%"]
    :local cur $gw
    :if ([:typeof $cut] = "num") do={ :set cur [:pick $gw ($cut + 1) [:len $gw]] }
    :local more true
    :local depth 0
    :while ($more && $depth < 5) do={
        :set depth ($depth + 1)
        :if ([:len [/interface find where name=$cur]] = 0) do={ $stop ("The internet route leaves by " . $cur . ", which is not an interface.") }
        :if ([:typeof [:find $wanKeep $cur]] = "nil") do={ :set wanKeep ($wanKeep, $cur) }
        :local kind [/interface get [find where name=$cur] type]
        :set more false
        :if ($kind = "vlan") do={ :set cur [/interface vlan get [find where name=$cur] interface]; :set more true }
        :if ($kind = "pppoe-out") do={ :set cur [/interface pppoe-client get [find where name=$cur] interface]; :set more true }
        :if ($kind = "bridge") do={ $stop ("The internet arrives through the bridge " . $cur . ". Take the internet port out of the bridge, then run the same command again.") }
    }
}

# Other uplinks the router dials or asks an address on (a failover line): kept as uplinks too.
:foreach c in=[/ip dhcp-client find where disabled=no] do={
    :local n [/ip dhcp-client get $c interface]
    :if ([:typeof [:find $wanKeep $n]] = "nil") do={ :set wanKeep ($wanKeep, $n) }
}
:foreach c in=[/interface pppoe-client find where disabled=no] do={
    :local n [/interface pppoe-client get $c name]
    :local parent [/interface pppoe-client get $c interface]
    :if ([:typeof [:find $wanKeep $n]] = "nil") do={ :set wanKeep ($wanKeep, $n) }
    :if ([:typeof [:find $wanKeep $parent]] = "nil") do={ :set wanKeep ($wanKeep, $parent) }
}

:if ([:len $wanExpected] > 0 && [:typeof [:find $wanKeep $wanExpected]] = "nil") do={
    $stop ("The office registered the internet port as " . $wanExpected . ", but this router's internet uses " . [:tostr $wanKeep] . ". Move the cable, or ask the office to register the right port.")
}
:foreach d in=$downKeep do={
    :if ([:typeof [:find $wanKeep $d]] != "nil") do={ $stop ("Port " . $d . " was chosen to feed another router, but this router's own internet uses it. Choose other downstream ports, or move the internet cable.") }
}
:log info ("IBS ZTP: internet uplink " . [:tostr $wanKeep] . "; downstream ports " . [:tostr $downKeep])

# 1. Identity, clock and management services
/system identity set name="{{identity}}"
/system clock set time-zone-autodetect=no time-zone-name="Africa/Nairobi"
{{timeServers}}
:do { /user remove [find name="{{apiUser}}"] } on-error={}
:do { /user group remove [find name="ibs-api-policy"] } on-error={}
/user group add name="ibs-api-policy" policy=api,read,write,test,!local,!telnet,!ssh,!ftp,!reboot,!winbox
/user add name="{{apiUser}}" group="ibs-api-policy" password="{{apiPassword}}"
/ip service set telnet disabled=yes
/ip service set ftp disabled=yes
/ip service set www-ssl disabled=yes
/ip service set api-ssl disabled=yes
# www stays open on port 80: the hotspot redirect is served by it. The firewall keeps the WAN out.
/ip service set www port=80 address="" disabled=no
/ip service set api port=8728 address="{{tunnelCidr}}" disabled=no
/ip service set ssh address="{{tunnelCidr}}" disabled=no
# WinBox is not limited by address here: that can also shut out WinBox by MAC address, the only
# way in for a technician at the router. The firewall below keeps WinBox by IP to the tunnel.
/ip service set winbox address="" disabled=no
# The log keeps 5000 lines; hotspot lines get a rule of their own and the controller's API sign-ins stay out
:do { /system logging action set [find name=memory] memory-lines=5000 } on-error={}
:do { /system logging set [find where action=memory and topics="info"] topics=info,!account,!hotspot } on-error={}
:do { :if ([:len [/system logging find where action=memory and topics="hotspot"]] = 0) do={ /system logging add topics=hotspot action=memory } } on-error={}

# 2. WAN and DNS. The uplink is never created or changed: it already worked for the fetch.
/ip dns set allow-remote-requests=yes cache-size=4096 servers=1.1.1.1,8.8.8.8
# Every interface of the uplink (VLAN, PPPoE dial-up, physical port) is in ibs-wan; NAT and the firewall follow it.
:if ([:len [/interface list find name="ibs-wan"]] = 0) do={ /interface list add name="ibs-wan" comment="IBS uplink" }
:do { /interface list member remove [find list="ibs-wan"] } on-error={}
:foreach n in=$wanKeep do={ :do { /interface list member add list="ibs-wan" interface=$n } on-error={} }

# 3. WireGuard management overlay (the router dials the controller)
:do { /interface wireguard peers remove [find interface="wg-ibs"] } on-error={}
:do { /ip address remove [find interface="wg-ibs"] } on-error={}
:do { /interface wireguard remove [find name="wg-ibs"] } on-error={}
/interface wireguard add name="wg-ibs" listen-port=13231 private-key="{{privateKey}}" mtu=1420 comment="IBS tunnel"
/ip address add address="{{vpnAddress}}" interface="wg-ibs" comment="IBS tunnel address"
/interface wireguard peers add interface="wg-ibs" public-key="{{serverKey}}" endpoint-address="{{endpointHost}}" endpoint-port={{endpointPort}} allowed-address="{{tunnelCidr}}" persistent-keepalive=25s comment="IBS controller"

# 4. SNMP telemetry, readable by the controller only
:do { /snmp community remove [find name="public"] } on-error={}
:do { /snmp community remove [find name="{{community}}"] } on-error={}
/snmp community add name="{{community}}" addresses="{{controller}}/32" read-access=yes write-access=no security=none
/snmp set enabled=yes trap-community="{{community}}" trap-version=2

# 5. One subscriber bridge over every port except the uplink and downstream ports, untagged.
# Split horizon: a port forwards to the router only, never to another customer port. A customer's
# own router on one port can then not disturb customers on the others (ADRINOLD-WESTLANDS,
# 9-13 Oct 2026: hotspot sign-ins on ether2 collapsed while a PPPoE customer's router sat on ether3,
# and recovered once it was unplugged). Hotspot, PPPoE and DHCP all talk to the router, so
# nothing customers use needs one port to reach another.
:if ([:len [/interface bridge find name="bridge-subscribers"]] = 0) do={
    /interface bridge add name="bridge-subscribers" protocol-mode=rstp vlan-filtering=no igmp-snooping=no comment="IBS subscriber bridge"
}
# WinBox by MAC address and neighbour discovery stay available on the customer ports, as on a
# factory router: without this a technician plugged into the router can no longer reach it.
:if ([:len [/interface list find name="LAN"]] = 0) do={ /interface list add name="LAN" comment="IBS local access" }
:do { /interface list member add list="LAN" interface="bridge-subscribers" } on-error={}
:do { /tool mac-server set allowed-interface-list=LAN } on-error={}
:do { /tool mac-server mac-winbox set allowed-interface-list=LAN } on-error={}
:do { /ip neighbor discovery-settings set discover-interface-list=LAN } on-error={}
:do { /interface bridge port remove [find] } on-error={}
:foreach port in=[/interface ethernet find] do={
    :local portName [/interface ethernet get $port name]
    :if ([:typeof [:find $wanKeep $portName]] = "nil" && [:typeof [:find $downKeep $portName]] = "nil") do={
        :do { /interface bridge port add bridge="bridge-subscribers" interface=$portName horizon=1 comment="IBS subscriber port" } on-error={}
    }
}
""";

    private static final String HOTSPOT_PROBE = """

# 6. Hotspot on the subscriber bridge, with MAC sign-in for devices that have no browser.
# Only where this RouterOS has a hotspot: the subscriber network below is built either way.
:local ibsHasHotspot true
:do { :local ibsProbe [:parse "/ip hotspot print count-only"]; $ibsProbe } on-error={ :set ibsHasHotspot false }
:if (!$ibsHasHotspot) do={ :log warning "IBS ZTP: this RouterOS has no hotspot menu; the hotspot is skipped, the subscriber network, PPPoE and the rest carry on" }
""";

    /** The old hotspot goes first: it holds the address pool the network below replaces. */
    private static final String HOTSPOT_TEARDOWN = """
:do { /ip hotspot remove [find] } on-error={}
:do { /ip hotspot profile remove [find name="hsprof-ibs"] } on-error={}
""";

    private static final String SUBSCRIBER_NETWORK = """
# 6a. The subscriber network on the bridge: gateway address, address pool and DHCP
:do { /ip dhcp-server remove [find interface="bridge-subscribers"] } on-error={}
:do { /ip dhcp-server network remove [find address="{{hs}}.0/24"] } on-error={}
:do { /ip address remove [find interface="bridge-subscribers"] } on-error={}
:do { /ip pool remove [find name="hs-pool"] } on-error={}
/ip pool add name="hs-pool" ranges={{hs}}.10-{{hs}}.254
/ip address add address={{hs}}.1/24 interface="bridge-subscribers" comment="IBS hotspot gateway"
/ip dhcp-server network add address={{hs}}.0/24 gateway={{hs}}.1 dns-server={{hs}}.1 comment="IBS hotspot"
/ip dhcp-server add name="hs-dhcp" interface="bridge-subscribers" address-pool="hs-pool" lease-time=1h disabled=no
""";

    /*
     * keepalive-timeout=15m on the default user profile (every RADIUS login uses it): with the
     * RouterOS default of 2m, a signed-in phone whose Wi-Fi slept with the screen off was signed
     * out and shown the portal again (Lost-Service, 57% of hotspot logouts in the week to
     * 10 Nov 2026). Paid time ends at a fixed time in RADIUS, so the longer wait costs nothing.
     */
    private static final String HOTSPOT = """
# 6b. The hotspot and its walled garden
:local hsDir "hotspot"
:if ([:len [/file find name="flash"]] > 0) do={ :set hsDir "flash/hotspot" }
/ip hotspot profile add name="hsprof-ibs" hotspot-address={{hs}}.1 html-directory=$hsDir login-by=cookie,http-pap,http-chap,mac mac-auth-mode=mac-as-username-and-password radius-mac-format=XX:XX:XX:XX:XX:XX http-cookie-lifetime=3d use-radius=yes radius-accounting=yes radius-interim-update=5m
/ip hotspot add name="hotspot-ibs" interface="bridge-subscribers" profile="hsprof-ibs" address-pool="hs-pool" disabled=no
/ip hotspot user profile set [find] idle-timeout=none keepalive-timeout=30m
:do { /ip hotspot walled-garden remove [find dynamic=no] } on-error={}
:do { /ip hotspot walled-garden ip remove [find dynamic=no] } on-error={}
""";

    private static final String PPPOE = """

# 7. PPPoE server on the same bridge
:do { /interface pppoe-server server remove [find service-name="IBS-Broadband"] } on-error={}
:do { /ppp profile remove [find name="ibs-pppoe-profile"] } on-error={}
:do { /ip pool remove [find name="pppoe-pool"] } on-error={}
/ip pool add name="pppoe-pool" ranges={{ppp}}.10-{{ppp}}.254
/ppp profile add name="ibs-pppoe-profile" local-address={{ppp}}.1 remote-address="pppoe-pool" dns-server=1.1.1.1,8.8.8.8 change-tcp-mss=yes
/interface pppoe-server server add service-name="IBS-Broadband" interface="bridge-subscribers" default-profile="ibs-pppoe-profile" authentication=mschap2,mschap1,chap,pap keepalive-timeout=30 one-session-per-host=yes disabled=no
/ppp aaa set use-radius=yes accounting=yes interim-update=5m
""";

    private static final String RADIUS_AND_FIREWALL = """

# 8. RADIUS over the tunnel, with disconnect and change-of-authorisation
:do { /radius remove [find] } on-error={}
/radius add service=hotspot,ppp address="{{controller}}" secret="{{radiusSecret}}" authentication-port=1812 accounting-port=1813 timeout=3s src-address="{{vpnIp}}" comment="IBS RADIUS"
/radius incoming set accept=yes port=3799
# The RADIUS entry sends from the tunnel address. If the router starts it before the tunnel is up,
# RouterOS can keep it stuck on "binding: Address not available" and every sign-in times out
# (seen on BEESMART C - WESTLANDS, 2026-10-14). A minute after every start it is switched off and on.
:do { /system scheduler remove [find name="ibs-radius-rearm"] } on-error={}
/system scheduler add name="ibs-radius-rearm" start-time=startup interval=0 comment="IBS: re-arm RADIUS once the tunnel is up" on-event=":delay 60s; /radius disable [find where address=\\\"{{controller}}\\\"]; :delay 2s; /radius enable [find where address=\\\"{{controller}}\\\"]"

# 9. NAT, MSS clamp and firewall. No FastTrack: it would bypass the per-subscriber queues.
:do { /ip firewall nat remove [find dynamic=no] } on-error={}
/ip firewall nat add chain=srcnat action=masquerade out-interface-list="ibs-wan" comment="IBS NAT"
:do { /ip firewall mangle remove [find dynamic=no] } on-error={}
/ip firewall mangle add chain=forward protocol=tcp tcp-flags=syn action=change-mss new-mss=1360 out-interface-list="ibs-wan" comment="IBS clamp forward MSS"
/ip firewall mangle add chain=output protocol=tcp tcp-flags=syn action=change-mss new-mss=1360 out-interface-list="ibs-wan" comment="IBS clamp output MSS"
:do { /ip firewall filter remove [find dynamic=no] } on-error={}
/ip firewall filter add chain=input action=accept connection-state=established,related comment="IBS established"
/ip firewall filter add chain=input action=drop connection-state=invalid comment="IBS invalid"
/ip firewall filter add chain=input action=accept in-interface="wg-ibs" comment="IBS management overlay"
/ip firewall filter add chain=input action=drop protocol=tcp dst-port=8291 comment="IBS WinBox by IP over the tunnel only"
/ip firewall filter add chain=input action=reject reject-with=tcp-reset protocol=tcp dst-port=853 comment="IBS no private DNS"
/ip firewall filter add chain=input action=accept protocol=udp dst-port=67 in-interface="bridge-subscribers" comment="IBS subscriber DHCP"
/ip firewall filter add chain=input action=accept protocol=udp dst-port=53 in-interface="bridge-subscribers" comment="IBS subscriber DNS"
/ip firewall filter add chain=input action=accept protocol=tcp dst-port=53 in-interface="bridge-subscribers" comment="IBS subscriber DNS"
/ip firewall filter add chain=input action=accept protocol=tcp dst-port=80 in-interface="bridge-subscribers" comment="IBS hotspot redirect"
/ip firewall filter add chain=input action=accept protocol=udp dst-port=67 in-interface-list="ibs-downlink" comment="IBS downstream router DHCP"
/ip firewall filter add chain=input action=accept protocol=udp dst-port=53 in-interface-list="ibs-downlink" comment="IBS downstream router DNS"
/ip firewall filter add chain=input action=accept protocol=tcp dst-port=53 in-interface-list="ibs-downlink" comment="IBS downstream router DNS"
/ip firewall filter add chain=input action=drop in-interface-list="ibs-wan" comment="IBS drop WAN inbound"
/ip firewall filter add chain=forward action=accept connection-state=established,related comment="IBS established"
/ip firewall filter add chain=forward action=drop connection-state=invalid comment="IBS invalid"
/ip firewall filter add chain=forward action=reject reject-with=tcp-reset protocol=tcp dst-port=853 comment="IBS no private DNS"
/ip firewall filter add chain=forward action=drop in-interface-list="ibs-wan" connection-state=new connection-nat-state=!dstnat comment="IBS drop WAN inbound"
/ip firewall filter add chain=forward action=drop in-interface-list="ibs-downlink" out-interface="bridge-subscribers" connection-state=new comment="IBS downstream routers stay off customer ports"
/ip firewall filter add chain=forward action=drop in-interface="bridge-subscribers" out-interface-list="ibs-downlink" connection-state=new comment="IBS customers stay off downstream routers"
""";

    private static final String LOGIN_PAGE = """

# 10. This router's own hotspot login page (signed router id; valid for this router only)
:delay 3s
:local hsDir "hotspot"
:if ([:len [/file find name="flash"]] > 0) do={ :set hsDir "flash/hotspot" }
:do { /tool fetch url="{{loginPageUrl}}" dst-path=($hsDir . "/login.html") check-certificate={{certificate}} } on-error={ :log error "IBS ZTP: the hotspot login page could not be fetched; sync hotspot files from the dashboard" }
""";

    private static final String FINISH = """

# 11. Report back, then remove the script file: it holds this router's keys
:local ibsReport "{{completionUrl}}"
{{reportNoHotspot}}:do { /tool fetch url=$ibsReport keep-result=no check-certificate={{certificate}} } on-error={ :log warning "IBS ZTP: the completion report did not reach the controller" }
:log info "IBS ZTP: provisioning complete"
:do { /file remove [find name="ibs-init.rsc"] } on-error={}
""";

    /**
     * Section 5b: each downstream port becomes a routed point-to-point link (a /30) with one address
     * handed out by DHCP to the router plugged in there. The /30 is worked out from this router's
     * tunnel address, so it is the same every time the script runs and never repeats on another
     * router: two linked routers cannot end up on the same link network, however they are chained.
     */
    static String downlinkSection(String vpnIp, List<String> ports) {
        StringBuilder out = new StringBuilder("""

# 5b. Downstream links: ports that hand the internet on to another router, outside the customer bridge.
:if ([:len [/interface list find name="ibs-downlink"]] = 0) do={ /interface list add name="ibs-downlink" comment="IBS downstream routers" }
:do { /interface list member remove [find list="ibs-downlink"] } on-error={}
""");
        for (int slot = 0; slot < ports.size(); slot++) {
            String port = q(ports.get(slot));
            long net = downlinkNetwork(vpnIp, slot);
            String network = ipv4(net), gateway = ipv4(net + 1), client = ipv4(net + 2);
            out.append(":if ([:len [/interface find where name=\"").append(port).append("\"]] = 0) do={ :log warning \"IBS ZTP: downstream port ")
                    .append(port).append(" does not exist on this router; skipped\" } else={\n")
                    .append("    :do { /ip dhcp-server remove [find name=\"ibs-down-").append(port).append("\"] } on-error={}\n")
                    .append("    :do { /ip dhcp-server network remove [find comment=\"IBS downstream ").append(port).append("\"] } on-error={}\n")
                    .append("    :do { /ip pool remove [find name=\"ibs-down-").append(port).append("\"] } on-error={}\n")
                    .append("    :do { /ip address remove [find interface=\"").append(port).append("\"] } on-error={}\n")
                    .append("    /ip address add address=").append(gateway).append("/30 interface=\"").append(port).append("\" comment=\"IBS downstream link\"\n")
                    .append("    /ip pool add name=\"ibs-down-").append(port).append("\" ranges=").append(client).append("-").append(client).append("\n")
                    .append("    /ip dhcp-server network add address=").append(network).append("/30 gateway=").append(gateway)
                    .append(" dns-server=").append(gateway).append(" comment=\"IBS downstream ").append(port).append("\"\n")
                    .append("    /ip dhcp-server add name=\"ibs-down-").append(port).append("\" interface=\"").append(port)
                    .append("\" address-pool=\"ibs-down-").append(port).append("\" lease-time=1d disabled=no\n")
                    .append("    /interface list member add list=\"ibs-downlink\" interface=\"").append(port).append("\"\n")
                    .append("    :do { /interface list member add list=\"LAN\" interface=\"").append(port).append("\" } on-error={}\n")
                    .append("}\n");
        }
        return out.toString();
    }

    /**
     * The /30 for one downstream port, inside 172.16.0.0/12. The tunnel address is unique per router
     * and its last two octets give 65,536 routers × 4 ports × 4 addresses = the whole /12.
     */
    static long downlinkNetwork(String vpnIp, int slot) {
        if (slot < 0 || slot > 3) throw new IllegalArgumentException("at most 4 downstream ports");
        String[] octets = vpnIp == null ? new String[0] : vpnIp.trim().split("\\.");
        if (octets.length != 4) throw new IllegalArgumentException("Invalid tunnel address " + vpnIp);
        long index = Long.parseLong(octets[2]) * 256 + Long.parseLong(octets[3]);
        return (172L << 24 | 16L << 16) + (index * 4 + slot) * 4;
    }

    private static String ipv4(long address) {
        return ((address >> 24) & 0xFF) + "." + ((address >> 16) & 0xFF) + "." + ((address >> 8) & 0xFF) + "." + (address & 0xFF);
    }

    /**
     * Read-only command for the technician to paste before the provisioning command. It prints what
     * the script will keep as the internet, which ports go downstream and which become customer
     * ports, using the same rules as section 0. It changes nothing.
     */
    public static String preflightCommand(List<String> downlinks) {
        String down = q(String.join(",", downlinks == null ? List.of() : downlinks));
        // the version first: the route lookup below is RouterOS 7 syntax and fails on 6
        return ":local v [/system resource get version]; :put (\"RouterOS: \" . $v); "
                + ":if ([:tonum [:pick $v 0 [:find $v \".\"]]] < 7) do={ :put \"STOP: this router needs RouterOS "
                + RouterOsVersion.MINIMUM_ZTP + " or later; upgrade it first\" }; "
                + ":local keep [:toarray \"\"]; :local down [:toarray \"" + down + "\"]; "
                + ":foreach r in=[/ip route find where dst-address=\"0.0.0.0/0\" && active && routing-table=\"main\"] do={ "
                + ":local gw [:tostr [/ip route get $r immediate-gw]]; :local c [:find $gw \"%\"]; "
                + ":if ([:typeof $c]=\"num\") do={ :set gw [:pick $gw ($c+1) [:len $gw]] }; :local more true; :local d 0; "
                + ":while ($more && $d < 5) do={ :set d ($d+1); :set keep ($keep, $gw); :local k [/interface get [find where name=$gw] type]; :set more false; "
                + ":if ($k=\"vlan\") do={ :set gw [/interface vlan get [find where name=$gw] interface]; :set more true }; "
                + ":if ($k=\"pppoe-out\") do={ :set gw [/interface pppoe-client get [find where name=$gw] interface]; :set more true }; "
                + ":if ($k=\"bridge\") do={ :put (\"STOP: internet arrives through bridge \" . $gw) } } }; "
                + ":foreach c in=[/ip dhcp-client find where disabled=no] do={ :set keep ($keep, [/ip dhcp-client get $c interface]) }; "
                + ":foreach c in=[/interface pppoe-client find where disabled=no] do={ :set keep ($keep, [/interface pppoe-client get $c name], [/interface pppoe-client get $c interface]) }; "
                + ":put (\"Internet: \" . [:tostr $keep]); "
                + ":foreach p in=$down do={ :if ([:typeof [:find $keep $p]]!=\"nil\") do={ :put (\"STOP: \" . $p . \" is chosen as downstream but carries this router's internet\") } else={ :put (\"Downstream port: \" . $p) } }; "
                + ":foreach p in=[/interface ethernet find] do={ :local n [/interface ethernet get $p name]; "
                + ":if ([:typeof [:find $keep $n]]=\"nil\" && [:typeof [:find $down $n]]=\"nil\") do={ :put (\"Customer port: \" . $n) } }";
    }

    public void validateProvisioningConfiguration() { validateInfrastructure(); }

    private Key signingKey() { if (jwtSecret == null || jwtSecret.isBlank()) throw new IllegalStateException("ZTP JWT configuration is missing"); return Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8)); }
    private void validateInfrastructure() { signingKey(); if (radiusSecret == null || radiusSecret.isBlank() || serverPublicKey == null || !serverPublicKey.matches("^[A-Za-z0-9+/=]{44}$") || serverEndpoint == null || serverEndpoint.isBlank() || !tunnelCidr.matches("^\\d{1,3}\\.\\d{1,3}\\.0\\.0/16$") || !hotspotPrefix.matches("^\\d{1,3}(\\.\\d{1,3}){2}$") || !pppoePrefix.matches("^\\d{1,3}(\\.\\d{1,3}){2}$")) throw new IllegalStateException("Required ZTP infrastructure configuration is missing or invalid"); }
    private String endpointHost() { String[] p = serverEndpoint.split(":"); if (p.length != 2 || p[0].isBlank() || !p[1].matches("\\d{1,5}")) throw new IllegalStateException("Invalid WireGuard endpoint"); return p[0]; }
    private String endpointPort() { return serverEndpoint.substring(serverEndpoint.lastIndexOf(':') + 1); }
    private static String q(String value) { return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("\r", "").replace("\n", ""); }
}
