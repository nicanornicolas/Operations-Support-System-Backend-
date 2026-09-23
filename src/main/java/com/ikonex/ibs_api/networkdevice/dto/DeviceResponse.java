package com.ikonex.ibs_api.networkdevice.dto;

import java.time.LocalDateTime;

public class DeviceResponse {

    private Long id;
    private String name;
    private String ipAddress;
    private Integer port;
    private String location;
    private Boolean active;
    private LocalDateTime createdAt;

    private String deviceType;
    private String site;
    private String region;
    private Boolean online;
    private Boolean apiAuthenticated;
    private String healthDetail;
    private LocalDateTime lastCheckedAt;
    private LocalDateTime lastSeenAt;
    private String cpuLoad;
    private String uptime;
    private String stationId;
    private String companyId;
    private String coaSecret;

    private Integer winboxTunnelPort;
    private Boolean webfigProxyEnabled;
    private LocalDateTime tunnelExpiresAt;
    private String winboxTunnelAddress;
    private String webConsoleUrl;

    public DeviceResponse(Long id, String name, String ipAddress, Integer port,
                          String location, Boolean active, LocalDateTime createdAt,
                          String deviceType, String site, String region,
                          Boolean online, String cpuLoad, String uptime) {
        this(id, name, ipAddress, port, location, active, createdAt, deviceType, site, region, online, cpuLoad, uptime, null, null);
    }

    public DeviceResponse(Long id, String name, String ipAddress, Integer port,
                          String location, Boolean active, LocalDateTime createdAt,
                          String deviceType, String site, String region,
                          Boolean online, String cpuLoad, String uptime,
                          String stationId, String companyId) {
        this(id, name, ipAddress, port, location, active, createdAt, deviceType, site, region, online, cpuLoad, uptime, stationId, companyId, null);
    }

    public DeviceResponse(Long id, String name, String ipAddress, Integer port,
                          String location, Boolean active, LocalDateTime createdAt,
                          String deviceType, String site, String region,
                          Boolean online, String cpuLoad, String uptime,
                          String stationId, String companyId, String coaSecret) {

        this.id = id;
        this.name = name;
        this.ipAddress = ipAddress;
        this.port = port;
        this.location = location;
        this.active = active;
        this.createdAt = createdAt;
        this.deviceType = deviceType;
        this.site = site;
        this.region = region;
        this.online = online;
        this.cpuLoad = cpuLoad;
        this.uptime = uptime;
        this.stationId = stationId;
        this.companyId = companyId;
        this.coaSecret = coaSecret;
    }

   
    public Long getId() { return id; }
    public String getName() { return name; }
    public String getIpAddress() { return ipAddress; }
    public Integer getPort() { return port; }
    public String getLocation() { return location; }
    public Boolean getActive() { return active; }
    public LocalDateTime getCreatedAt() { return createdAt; }

    public String getDeviceType() { return deviceType; }
    public String getSite() { return site; }
    public String getRegion() { return region; }
    public Boolean getOnline() { return online; }
    public Boolean getApiAuthenticated() { return apiAuthenticated; }
    public String getHealthDetail() { return healthDetail; }
    public LocalDateTime getLastCheckedAt() { return lastCheckedAt; }
    public LocalDateTime getLastSeenAt() { return lastSeenAt; }
    public void setHealth(Boolean apiAuthenticated, String healthDetail, LocalDateTime lastCheckedAt, LocalDateTime lastSeenAt) {
        this.apiAuthenticated = apiAuthenticated;
        this.healthDetail = healthDetail;
        this.lastCheckedAt = lastCheckedAt;
        this.lastSeenAt = lastSeenAt;
    }
    public void setTunnel(Integer winboxTunnelPort, Boolean webfigProxyEnabled, LocalDateTime tunnelExpiresAt) {
        this.winboxTunnelPort = winboxTunnelPort;
        this.webfigProxyEnabled = webfigProxyEnabled;
        this.tunnelExpiresAt = tunnelExpiresAt;
    }
    public void setTunnelEndpoints(String winboxTunnelAddress, String webConsoleUrl) {
        this.winboxTunnelAddress = winboxTunnelAddress;
        this.webConsoleUrl = webConsoleUrl;
    }
    public String getCpuLoad() { return cpuLoad; }
    public String getUptime() { return uptime; }
    public String getStationId() { return stationId; }
    public String getCompanyId() { return companyId; }
    public Integer getWinboxTunnelPort() { return winboxTunnelPort; }
    public Boolean getWebfigProxyEnabled() { return webfigProxyEnabled; }
    public LocalDateTime getTunnelExpiresAt() { return tunnelExpiresAt; }
    public String getWinboxTunnelAddress() { return winboxTunnelAddress; }
    public String getWebConsoleUrl() { return webConsoleUrl; }
}
