package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.entity.ProvisioningSession;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;

@Service
public class ScriptTemplateEngine {
    @Value("${jwt.secret:}") private String jwtSecret;
    @Value("${radius.client.secret:${RADIUS_CLIENT_SECRET:${RADIUS_SHARED_SECRET:}}}") private String radiusSecret;
    @Value("${wireguard.server.public-key:${WIREGUARD_SERVER_PUBLIC_KEY:}}") private String serverPublicKey;
    @Value("${wireguard.server.endpoint:${WIREGUARD_SERVER_ENDPOINT:}}") private String serverEndpoint;
    @Value("${wireguard.tunnel.base-ip:${WIREGUARD_TUNNEL_BASE_IP:10.8.0.0/16}}") private String tunnelCidr;
    @Value("${ztp.controller.tunnel-ip:10.8.0.1}") private String controllerTunnelIp;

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
        return ":log error \"IBS ZTP bootstrap rejected. Request a new provisioning command.\";";
    }

    public String compile(NetworkDevice device, ProvisioningSession session, String privateKey, String apiPassword) {
        validateProvisioningConfiguration();
        String endpointHost = endpointHost();
        String endpointPort = endpointPort();
        String vpnIp = session.getVpnIp() + "/16";
        String portalHost = URI.create(session.getBootstrapOrigin()).getHost();
        if (portalHost == null || portalHost.isBlank()) throw new IllegalStateException("Invalid bootstrap origin");
        String name = q(device.getName()), user = q(device.getUsername()), password = q(apiPassword);
        String community = q(device.getSnmpCommunity()), radius = q(radiusSecret);
        return String.format("""
# IBS ZTP full-profile configuration. This replaces matching RouterOS configuration.
# 1. Base system and management hardening
/system identity set name=\"%s\"
/system clock set time-zone-name=\"Africa/Nairobi\"
/system ntp client set enabled=yes mode=unicast
:do { /system ntp client servers remove [find] } on-error={}
/system ntp client servers add address=0.ke.pool.ntp.org
/ip service set telnet disabled=yes
/ip service set ftp disabled=yes
/ip service set www port=80 address=\"%s\" disabled=no
/ip service set www-ssl disabled=yes
/ip service set api-ssl disabled=yes
:do { /user remove [find name=\"%s\"] } on-error={}
:do { /user group remove [find name=\"ibs-api-policy\"] } on-error={}
/user group add name=\"ibs-api-policy\" policy=api,read,write,test,!local,!telnet,!ssh,!ftp,!reboot,!winbox
/user add name=\"%s\" group=\"ibs-api-policy\" password=\"%s\"
/ip service set api port=8728 address=\"%s\" disabled=no
/ip service set ssh address=\"%s\" disabled=no
/ip service set winbox address=\"%s\" disabled=no

# 2. WireGuard management overlay
:do { /interface wireguard peers remove [find interface=\"wg-ibs\"] } on-error={}
:do { /interface wireguard remove [find name=\"wg-ibs\"] } on-error={}
/interface wireguard add name=\"wg-ibs\" listen-port=13231 private-key=\"%s\" mtu=1420
/ip address add address=\"%s\" interface=\"wg-ibs\"
/interface wireguard peers add interface=\"wg-ibs\" public-key=\"%s\" endpoint-address=\"%s\" endpoint-port=%s allowed-address=\"%s\" persistent-keepalive=15s

# 3. SNMPv2c high-capacity telemetry
:do { /snmp community remove [find name=\"public\"] } on-error={}
:do { /snmp community remove [find name=\"%s\"] } on-error={}
/snmp community add name=\"%s\" addresses=\"%s/32\" read-access=yes write-access=no security=none
/snmp set enabled=yes location=\"%s\" trap-community=\"%s\" trap-version=2

# 4. Subscriber bridge and VLANs
:do { /interface bridge add name=\"bridge-subscribers\" vlan-filtering=yes igmp-snooping=yes } on-error={}
:do { /interface bridge port add bridge=\"bridge-subscribers\" interface=ether2 } on-error={}
:do { /interface bridge port add bridge=\"bridge-subscribers\" interface=ether3 } on-error={}
:do { /interface vlan add name=\"vlan10-hotspot\" vlan-id=10 interface=\"bridge-subscribers\" } on-error={}
:do { /interface vlan add name=\"vlan20-pppoe\" vlan-id=20 interface=\"bridge-subscribers\" } on-error={}
:do { /interface vlan add name=\"vlan30-iptv\" vlan-id=30 interface=\"bridge-subscribers\" } on-error={}

# 5. Hotspot and walled garden
:do { /ip pool remove [find name=\"hs-pool\"] } on-error={}
/ip pool add name=\"hs-pool\" ranges=10.5.50.100-10.5.50.254
:do { /ip address remove [find interface=\"vlan10-hotspot\"] } on-error={}
/ip address add address=10.5.50.1/24 interface=\"vlan10-hotspot\"
:do { /ip dhcp-server remove [find name=\"hs-dhcp\"] } on-error={}
/ip dhcp-server add name=\"hs-dhcp\" address-pool=\"hs-pool\" interface=\"vlan10-hotspot\" disabled=no
:do { /ip hotspot profile remove [find name=\"hsprof-ibs\"] } on-error={}
/ip hotspot profile add name=\"hsprof-ibs\" hotspot-address=10.5.50.1 use-radius=yes radius-accounting=yes
:do { /ip hotspot remove [find name=\"hotspot-core\"] } on-error={}
/ip hotspot add name=\"hotspot-core\" interface=\"vlan10-hotspot\" profile=\"hsprof-ibs\" address-pool=\"hs-pool\"
/ip hotspot walled-garden remove [find]
/ip hotspot walled-garden add dst-host=\"%s\"

# 6. PPPoE service
:do { /ip pool remove [find name=\"pppoe-pool\"] } on-error={}
/ip pool add name=\"pppoe-pool\" ranges=10.10.0.2-10.10.255.254
:do { /ppp profile remove [find name=\"ibs-pppoe-profile\"] } on-error={}
/ppp profile add name=\"ibs-pppoe-profile\" local-address=10.10.0.1 remote-pool=\"pppoe-pool\" dns-server=1.1.1.1,8.8.8.8
:do { /interface pppoe-server server remove [find service-name=\"IBS-Broadband\"] } on-error={}
/interface pppoe-server server add service-name=\"IBS-Broadband\" interface=\"vlan20-pppoe\" default-profile=\"ibs-pppoe-profile\" authentication=mschap2,mschap1,chap disabled=no
/ppp aaa set use-radius=yes accounting=yes interim-update=5m

# 7. IPTV multicast
:do { /ip address remove [find interface=\"vlan30-iptv\"] } on-error={}
/ip address add address=10.30.0.1/24 interface=\"vlan30-iptv\"
:do { /routing igmp-proxy interface remove [find] } on-error={}
/routing igmp-proxy interface add interface=ether1 upstream=yes
/routing igmp-proxy interface add interface=\"vlan30-iptv\" upstream=no

# 8. FreeRADIUS and RFC 5176 CoA
/radius remove [find]
/radius add service=hotspot,ppp address=\"%s\" secret=\"%s\" authentication-port=1812 accounting-port=1813
/radius incoming set accept=yes port=3799

# 9. NAT and router protection
/ip firewall nat remove [find]
/ip firewall nat add chain=srcnat action=masquerade out-interface=ether1
/ip firewall nat add chain=srcnat action=masquerade src-address=10.5.50.0/24
/ip firewall nat add chain=srcnat action=masquerade src-address=10.10.0.0/16
/ip firewall filter remove [find dynamic=no]
/ip firewall filter add chain=input action=accept connection-state=established,related
/ip firewall filter add chain=input action=accept protocol=udp dst-port=13231
/ip firewall filter add chain=input action=accept protocol=udp dst-port=3799 src-address=\"%s\"
/ip firewall filter add chain=input action=accept protocol=udp dst-port=161 src-address=\"%s\"
/ip firewall filter add chain=input action=accept protocol=tcp dst-port=8728 src-address=\"%s\"
/ip firewall filter add chain=input action=drop in-interface=ether1
:log info \"IBS ZTP provisioning complete\"
""", name, tunnelCidr, user, user, password, tunnelCidr, tunnelCidr, tunnelCidr, privateKey, vpnIp,
                serverPublicKey, endpointHost, endpointPort, tunnelCidr, community, community, controllerTunnelIp,
                name, community, q(portalHost), controllerTunnelIp, radius, controllerTunnelIp,
                controllerTunnelIp, controllerTunnelIp);
    }

    public void validateProvisioningConfiguration() { validateInfrastructure(); }

    private Key signingKey() { if (jwtSecret == null || jwtSecret.isBlank()) throw new IllegalStateException("ZTP JWT configuration is missing"); return Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8)); }
    private void validateInfrastructure() { signingKey(); if (radiusSecret == null || radiusSecret.isBlank() || serverPublicKey == null || !serverPublicKey.matches("^[A-Za-z0-9+/=]{44}$") || serverEndpoint == null || serverEndpoint.isBlank() || !tunnelCidr.matches("^\\d{1,3}\\.\\d{1,3}\\.0\\.0/16$")) throw new IllegalStateException("Required ZTP infrastructure configuration is missing or invalid"); }
    private String endpointHost() { String[] p = serverEndpoint.split(":"); if (p.length != 2 || p[0].isBlank() || !p[1].matches("\\d{1,5}")) throw new IllegalStateException("Invalid WireGuard endpoint"); return p[0]; }
    private String endpointPort() { return serverEndpoint.substring(serverEndpoint.lastIndexOf(':') + 1); }
    private String q(String value) { return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("\r", "").replace("\n", ""); }
}
