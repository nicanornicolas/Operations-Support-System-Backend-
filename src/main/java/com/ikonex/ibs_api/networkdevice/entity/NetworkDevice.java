package com.ikonex.ibs_api.networkdevice.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "network_device")
public class NetworkDevice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // BASIC INFO
    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "ip_address", nullable = false, length = 100)
    private String ipAddress;

    @Column
    private Integer port;

    // DEVICE TYPE (IMPORTANT)
    @Column(name = "device_type", length = 20)
    private String deviceType; // MIKROTIK / SWITCH / ROUTER

    // AUTH (only for MikroTik)
    @Column(length = 100)
    private String username;

    @Column(columnDefinition = "TEXT")
    private String password;

    // SNMP (only for switches)
    @Column(name = "snmp_community", length = 100)
    private String snmpCommunity;

    @Column(name = "snmp_version", length = 10)
    private String snmpVersion;

    // LOCATION
    @Column(length = 100)
    private String site;

    @Column(length = 100)
    private String region;

    @Column(length = 100)
    private String location;

    // STATUS
    @Column(nullable = false)
    private Boolean active = true;

    @Column(nullable = false)
    private Boolean online = false;

    // MONITORING
    @Column(name = "last_checked_at")
    private LocalDateTime lastCheckedAt;

    @Column(name = "last_seen_at")
    private LocalDateTime lastSeenAt;

    // PERFORMANCE
    @Column(name = "cpu_load", length = 10)
    private String cpuLoad;

    @Column(length = 50)
    private String uptime;

    // CAPACITY
    @Column(name = "max_sessions")
    private Integer maxSessions;

    @Column(name = "current_sessions")
    private Integer currentSessions;

    // META
    @Column(columnDefinition = "TEXT")
    private String description;

    // CREATED
    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

 // In NetworkDevice.java
    @Column(name = "vpn_ip")
    private String vpnIp;

   

    public Long getId() { return id; }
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
}