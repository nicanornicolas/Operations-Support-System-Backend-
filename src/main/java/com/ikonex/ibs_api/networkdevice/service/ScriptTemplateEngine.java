package com.ikonex.ibs_api.networkdevice.service;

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
    public record ScriptParameters(String identity, String apiUsername, String apiPassword, String snmpCommunity,
                                   String wireguardPrivateKey, String vpnIp, String wanInterface,
                                   boolean hotspot, boolean pppoe, List<String> portalHosts,
                                   String loginPageUrl, String completionUrl, boolean checkCertificate) {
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
        String wan = q(p.wanInterface());
        String certificate = p.checkCertificate() ? "yes" : "no";
        StringBuilder script = new StringBuilder(BASE);
        if (p.hotspot()) {
            script.append(HOTSPOT);
            for (String host : p.portalHosts()) {
                String h = q(host);
                script.append("/ip hotspot walled-garden add dst-host=\"*").append(h).append("*\" comment=\"IBS portal\"\n");
                script.append("/ip hotspot walled-garden ip add action=accept dst-host=\"").append(h).append("\" comment=\"IBS portal\"\n");
            }
            for (String host : WALLED_GARDEN_HOSTS) {
                script.append("/ip hotspot walled-garden add dst-host=\"").append(host).append("\" comment=\"IBS payment\"\n");
            }
            if (endpointHost().matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) {
                script.append("/ip hotspot walled-garden ip add action=accept dst-address=").append(endpointHost()).append(" comment=\"IBS server\"\n");
            }
            for (String cidr : walledGardenCidrs.split(",")) {
                if (cidr.trim().matches("^\\d{1,3}(\\.\\d{1,3}){3}(/\\d{1,2})?$")) {
                    script.append("/ip hotspot walled-garden ip add action=accept dst-address=").append(cidr.trim()).append(" comment=\"IBS payment\"\n");
                }
            }
        }
        if (p.pppoe()) {
            script.append(PPPOE);
        }
        script.append(RADIUS_AND_FIREWALL);
        if (p.hotspot()) {
            script.append(p.loginPageUrl() == null || p.loginPageUrl().isBlank()
                    ? ":log warning \"IBS ZTP: no hotspot login page was issued; sync hotspot files from the dashboard\"\n"
                    : LOGIN_PAGE);
        }
        script.append(FINISH);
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
        values.put("serverKey", serverPublicKey);
        values.put("endpointHost", endpointHost());
        values.put("endpointPort", endpointPort());
        values.put("radiusSecret", q(radiusSecret));
        values.put("wan", wan);
        values.put("hs", hotspotPrefix);
        values.put("ppp", pppoePrefix);
        values.put("certificate", certificate);
        values.put("loginPageUrl", q(p.loginPageUrl()));
        values.put("completionUrl", q(p.completionUrl()));
        String rendered = script.toString();
        for (Map.Entry<String, String> value : values.entrySet()) {
            rendered = rendered.replace("{{" + value.getKey() + "}}", value.getValue());
        }
        return rendered;
    }

    private static final List<String> WALLED_GARDEN_HOSTS = List.of("*.safaricom.co.ke", "*.safaricom.com");

    private static final String BASE = """
# IBS zero-touch provisioning. Replaces the matching RouterOS configuration.
:log info "IBS ZTP: starting"

# 1. Identity, clock and management services
/system identity set name="{{identity}}"
/system clock set time-zone-autodetect=no time-zone-name="Africa/Nairobi"
:do { /system ntp client set enabled=yes mode=unicast } on-error={}
:do { /system ntp client servers remove [find] } on-error={}
:do { /system ntp client servers add address=0.ke.pool.ntp.org } on-error={}
:do { /system ntp client servers add address=1.ke.pool.ntp.org } on-error={}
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

# 2. WAN and DNS. An existing WAN client (DHCP, PPPoE or static) is left alone.
:if ([:len [/ip dhcp-client find interface="{{wan}}"]] = 0 && [:len [/ip address find interface="{{wan}}"]] = 0 && [:len [/interface pppoe-client find interface="{{wan}}"]] = 0) do={
    /ip dhcp-client add interface="{{wan}}" disabled=no use-peer-dns=no use-peer-ntp=no add-default-route=yes comment="IBS WAN"
}
/ip dns set allow-remote-requests=yes cache-size=4096 servers=1.1.1.1,8.8.8.8
# The uplink is the WAN port plus any PPPoE dial-up running over it; NAT and the firewall follow this list.
:if ([:len [/interface list find name="ibs-wan"]] = 0) do={ /interface list add name="ibs-wan" comment="IBS uplink" }
:do { /interface list member remove [find list="ibs-wan"] } on-error={}
/interface list member add list="ibs-wan" interface="{{wan}}"
:foreach dial in=[/interface pppoe-client find interface="{{wan}}"] do={
    :do { /interface list member add list="ibs-wan" interface=[/interface pppoe-client get $dial name] } on-error={}
}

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

# 5. One subscriber bridge over every port except the WAN port, untagged.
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
    :if ($portName != "{{wan}}") do={
        :do { /interface bridge port add bridge="bridge-subscribers" interface=$portName horizon=1 comment="IBS subscriber port" } on-error={}
    }
}
""";

    private static final String HOTSPOT = """

# 6. Hotspot on the subscriber bridge, with MAC sign-in for devices that have no browser
:local hsDir "hotspot"
:if ([:len [/file find name="flash"]] > 0) do={ :set hsDir "flash/hotspot" }
:do { /ip hotspot remove [find] } on-error={}
:do { /ip hotspot profile remove [find name="hsprof-ibs"] } on-error={}
:do { /ip dhcp-server remove [find interface="bridge-subscribers"] } on-error={}
:do { /ip dhcp-server network remove [find address="{{hs}}.0/24"] } on-error={}
:do { /ip address remove [find interface="bridge-subscribers"] } on-error={}
:do { /ip pool remove [find name="hs-pool"] } on-error={}
/ip pool add name="hs-pool" ranges={{hs}}.10-{{hs}}.254
/ip address add address={{hs}}.1/24 interface="bridge-subscribers" comment="IBS hotspot gateway"
/ip dhcp-server network add address={{hs}}.0/24 gateway={{hs}}.1 dns-server={{hs}}.1 comment="IBS hotspot"
/ip dhcp-server add name="hs-dhcp" interface="bridge-subscribers" address-pool="hs-pool" lease-time=1h disabled=no
/ip hotspot profile add name="hsprof-ibs" hotspot-address={{hs}}.1 html-directory=$hsDir login-by=cookie,http-pap,http-chap,mac mac-auth-mode=mac-as-username-and-password radius-mac-format=XX:XX:XX:XX:XX:XX http-cookie-lifetime=3d use-radius=yes radius-accounting=yes radius-interim-update=5m
/ip hotspot add name="hotspot-ibs" interface="bridge-subscribers" profile="hsprof-ibs" address-pool="hs-pool" disabled=no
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
/ip firewall filter add chain=input action=drop in-interface-list="ibs-wan" comment="IBS drop WAN inbound"
/ip firewall filter add chain=forward action=accept connection-state=established,related comment="IBS established"
/ip firewall filter add chain=forward action=drop connection-state=invalid comment="IBS invalid"
/ip firewall filter add chain=forward action=reject reject-with=tcp-reset protocol=tcp dst-port=853 comment="IBS no private DNS"
/ip firewall filter add chain=forward action=drop in-interface-list="ibs-wan" connection-state=new connection-nat-state=!dstnat comment="IBS drop WAN inbound"
""";

    private static final String LOGIN_PAGE = """

# 10. This router's own hotspot login page (signed router id; valid for this router only)
:delay 3s
:do { /tool fetch url="{{loginPageUrl}}" dst-path=($hsDir . "/login.html") check-certificate={{certificate}} } on-error={ :log error "IBS ZTP: the hotspot login page could not be fetched; sync hotspot files from the dashboard" }
""";

    private static final String FINISH = """

# 11. Report back, then remove the script file: it holds this router's keys
:do { /tool fetch url="{{completionUrl}}" keep-result=no check-certificate={{certificate}} } on-error={ :log warning "IBS ZTP: the completion report did not reach the controller" }
:log info "IBS ZTP: provisioning complete"
:do { /file remove [find name="ibs-init.rsc"] } on-error={}
""";

    public void validateProvisioningConfiguration() { validateInfrastructure(); }

    private Key signingKey() { if (jwtSecret == null || jwtSecret.isBlank()) throw new IllegalStateException("ZTP JWT configuration is missing"); return Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8)); }
    private void validateInfrastructure() { signingKey(); if (radiusSecret == null || radiusSecret.isBlank() || serverPublicKey == null || !serverPublicKey.matches("^[A-Za-z0-9+/=]{44}$") || serverEndpoint == null || serverEndpoint.isBlank() || !tunnelCidr.matches("^\\d{1,3}\\.\\d{1,3}\\.0\\.0/16$") || !hotspotPrefix.matches("^\\d{1,3}(\\.\\d{1,3}){2}$") || !pppoePrefix.matches("^\\d{1,3}(\\.\\d{1,3}){2}$")) throw new IllegalStateException("Required ZTP infrastructure configuration is missing or invalid"); }
    private String endpointHost() { String[] p = serverEndpoint.split(":"); if (p.length != 2 || p[0].isBlank() || !p[1].matches("\\d{1,5}")) throw new IllegalStateException("Invalid WireGuard endpoint"); return p[0]; }
    private String endpointPort() { return serverEndpoint.substring(serverEndpoint.lastIndexOf(':') + 1); }
    private String q(String value) { return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("\r", "").replace("\n", ""); }
}
