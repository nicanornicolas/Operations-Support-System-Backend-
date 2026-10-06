package com.ikonex.ibs_api.networkdevice.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

@Entity
@Table(name = "network_device")
public class NetworkDevice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Identifies the router to the hotspot portal (signed, see RouterIdSigner). Never changes. */
    @Column(name = "public_id", nullable = false, updatable = false, unique = true)
    private java.util.UUID publicId = java.util.UUID.randomUUID();

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "ip_address", nullable = false, length = 100)
    private String ipAddress;

    @Column
    private Integer port;

    
    @Column(name = "device_type", length = 20)
    private String deviceType; 

    @Column(length = 100)
    private String username;

    // Router secrets: never serialized to JSON (defense in depth; the entity is not
    // a request body anywhere, so ignoring both directions is safe).
    @JsonIgnore
    @Column(columnDefinition = "TEXT")
    private String password;

   
    @JsonIgnore
    @Column(name = "snmp_community", length = 100)
    private String snmpCommunity;

    @Column(name = "snmp_version", length = 10)
    private String snmpVersion;

   
    @Column(length = 100)
    private String site;

    @Column(length = 100)
    private String region;

    @Column(length = 100)
    private String location;

  
    @Column(nullable = false)
    private Boolean active = true;

    @Column(nullable = false)
    private Boolean online = false;

    @Column(name = "api_authenticated", nullable = false)
    private Boolean apiAuthenticated = false;

    @Column(name = "health_detail", length = 255)
    private String healthDetail;

  
    @Column(name = "last_checked_at")
    private LocalDateTime lastCheckedAt;

    @Column(name = "last_seen_at")
    private LocalDateTime lastSeenAt;

   
    @Column(name = "cpu_load", length = 10)
    private String cpuLoad;

    @Column(length = 50)
    private String uptime;

  
    @Column(name = "max_sessions")
    private Integer maxSessions;

    @Column(name = "current_sessions")
    private Integer currentSessions;

  
    @Column(columnDefinition = "TEXT")
    private String description;

   
    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "vpn_ip", length = 50)
    private String vpnIp;

    @Column(name = "wireguard_public_key", length = 100, unique = true)
    private String wireguardPublicKey;

    @Column(name = "wireguard_status", length = 20)
    private String wireguardStatus;

   
    @Column(name = "hotspot_subnet", length = 20)
    private String hotspotSubnet;

    @JsonIgnore
    @Column(name = "coa_secret", length = 255)
    private String coaSecret;

    @Column(name = "arp_discovery_enabled", nullable = false)
    private Boolean arpDiscoveryEnabled = false;
    
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String jsonrecord;

   private LocalDateTime lastStatusUpdate;

    public Long getId() { return id; }
    public java.util.UUID getPublicId() { return publicId; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }

    public Integer getPort() { return port; }
    public void setPort(Integer port) { this.port = port; }

    public String getDeviceType() { return deviceType; }
    public void setDeviceType(String deviceType) { this.deviceType = deviceType; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public String getSnmpCommunity() { return snmpCommunity; }
    public void setSnmpCommunity(String snmpCommunity) { this.snmpCommunity = snmpCommunity; }

    public String getSnmpVersion() { return snmpVersion; }
    public void setSnmpVersion(String snmpVersion) { this.snmpVersion = snmpVersion; }

    public String getSite() { return site; }
    public void setSite(String site) { this.site = site; }

    public String getRegion() { return region; }
    public void setRegion(String region) { this.region = region; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public Boolean getActive() { return active; }
    public void setActive(Boolean active) { this.active = active; }

    public Boolean getOnline() { return online; }
    public void setOnline(Boolean online) { this.online = online; }

    public Boolean getApiAuthenticated() { return apiAuthenticated; }
    public void setApiAuthenticated(Boolean apiAuthenticated) { this.apiAuthenticated = apiAuthenticated; }

    public String getHealthDetail() { return healthDetail; }
    public void setHealthDetail(String healthDetail) { this.healthDetail = healthDetail; }

    public LocalDateTime getLastCheckedAt() { return lastCheckedAt; }
    public void setLastCheckedAt(LocalDateTime lastCheckedAt) { this.lastCheckedAt = lastCheckedAt; }

    public LocalDateTime getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(LocalDateTime lastSeenAt) { this.lastSeenAt = lastSeenAt; }

    public String getCpuLoad() { return cpuLoad; }
    public void setCpuLoad(String cpuLoad) { this.cpuLoad = cpuLoad; }

    public String getUptime() { return uptime; }
    public void setUptime(String uptime) { this.uptime = uptime; }

    public Integer getMaxSessions() { return maxSessions; }
    public void setMaxSessions(Integer maxSessions) { this.maxSessions = maxSessions; }

    public Integer getCurrentSessions() { return currentSessions; }
    public void setCurrentSessions(Integer currentSessions) { this.currentSessions = currentSessions; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public String getVpnIp() { return vpnIp; }
    public void setVpnIp(String vpnIp) { this.vpnIp = vpnIp; }

    public String getWireguardPublicKey() { return wireguardPublicKey; }
    public void setWireguardPublicKey(String wireguardPublicKey) { this.wireguardPublicKey = wireguardPublicKey; }

    public String getWireguardStatus() { return wireguardStatus; }
    public void setWireguardStatus(String wireguardStatus) { this.wireguardStatus = wireguardStatus; }

    public String getHotspotSubnet() { return hotspotSubnet; }
    public void setHotspotSubnet(String hotspotSubnet) { this.hotspotSubnet = hotspotSubnet; }

    public String getCoaSecret() { return coaSecret; }
    public void setCoaSecret(String coaSecret) { this.coaSecret = coaSecret; }

    public Boolean getArpDiscoveryEnabled() { return arpDiscoveryEnabled; }
    public void setArpDiscoveryEnabled(Boolean arpDiscoveryEnabled) { this.arpDiscoveryEnabled = arpDiscoveryEnabled; }
    
    public String getJsonrecord() 
    {
        return jsonrecord;
    }

    public void setJsonrecord(String jsonrecord) {
        this.jsonrecord = jsonrecord;
    }

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "router_role", length = 50)
    private String routerRole;

    @Column(name = "sub_location", length = 50)
    private String subLocation;

    @Column(name = "suffix_letter", length = 1)
    private String suffixLetter;

    public String getStationId() { return stationId; }
    public void setStationId(String stationId) { this.stationId = stationId; }

    public String getCompanyId() { return companyId; }
    public void setCompanyId(String companyId) { this.companyId = companyId; }

    public String getRouterRole() { return routerRole; }
    public void setRouterRole(String routerRole) { this.routerRole = routerRole; }

    public String getSubLocation() { return subLocation; }
    public void setSubLocation(String subLocation) { this.subLocation = subLocation; }

    public String getSuffixLetter() { return suffixLetter; }
    public void setSuffixLetter(String suffixLetter) { this.suffixLetter = suffixLetter; }

    // SNMP interface indices for throughput polling (nullable; service defaults 1/2)
    @Column(name = "wan_if_index")
    private Integer wanIfIndex;

    @Column(name = "lan_if_index")
    private Integer lanIfIndex;

    // Last-known SNMP throughput, Mbps, denormalized onto the row (mirrors cpu_load)
    @Column(name = "wan_rx_mbps")
    private Double wanRxMbps = 0.0;

    @Column(name = "wan_tx_mbps")
    private Double wanTxMbps = 0.0;

    @Column(name = "lan_rx_mbps")
    private Double lanRxMbps = 0.0;

    @Column(name = "lan_tx_mbps")
    private Double lanTxMbps = 0.0;

    public Integer getWanIfIndex() { return wanIfIndex; }
    public void setWanIfIndex(Integer wanIfIndex) { this.wanIfIndex = wanIfIndex; }

    public Integer getLanIfIndex() { return lanIfIndex; }
    public void setLanIfIndex(Integer lanIfIndex) { this.lanIfIndex = lanIfIndex; }

    public Double getWanRxMbps() { return wanRxMbps; }
    public void setWanRxMbps(Double wanRxMbps) { this.wanRxMbps = wanRxMbps; }

    public Double getWanTxMbps() { return wanTxMbps; }
    public void setWanTxMbps(Double wanTxMbps) { this.wanTxMbps = wanTxMbps; }

    public Double getLanRxMbps() { return lanRxMbps; }
    public void setLanRxMbps(Double lanRxMbps) { this.lanRxMbps = lanRxMbps; }

    public Double getLanTxMbps() { return lanTxMbps; }
    public void setLanTxMbps(Double lanTxMbps) { this.lanTxMbps = lanTxMbps; }

    // ── Track 1: remote-access tunnel lease (Phase 1A/1B) ──
    // Colocated on network_device only; allocation keys on network_device.id.
    @Column(name = "winbox_tunnel_port", unique = true)
    private Integer winboxTunnelPort;

    @Column(name = "webfig_proxy_enabled")
    private Boolean webfigProxyEnabled = false;

    @Column(name = "tunnel_authorized_ip", length = 45)
    private String tunnelAuthorizedIp;

    @Column(name = "tunnel_allocated_at")
    private LocalDateTime tunnelAllocatedAt;

    @Column(name = "tunnel_expires_at")
    private LocalDateTime tunnelExpiresAt;

    public Integer getWinboxTunnelPort() { return winboxTunnelPort; }
    public void setWinboxTunnelPort(Integer winboxTunnelPort) { this.winboxTunnelPort = winboxTunnelPort; }

    public Boolean getWebfigProxyEnabled() { return webfigProxyEnabled; }
    public void setWebfigProxyEnabled(Boolean webfigProxyEnabled) { this.webfigProxyEnabled = webfigProxyEnabled; }

    public String getTunnelAuthorizedIp() { return tunnelAuthorizedIp; }
    public void setTunnelAuthorizedIp(String tunnelAuthorizedIp) { this.tunnelAuthorizedIp = tunnelAuthorizedIp; }

    public LocalDateTime getTunnelAllocatedAt() { return tunnelAllocatedAt; }
    public void setTunnelAllocatedAt(LocalDateTime tunnelAllocatedAt) { this.tunnelAllocatedAt = tunnelAllocatedAt; }

    public LocalDateTime getTunnelExpiresAt() { return tunnelExpiresAt; }
    public void setTunnelExpiresAt(LocalDateTime tunnelExpiresAt) { this.tunnelExpiresAt = tunnelExpiresAt; }
}
