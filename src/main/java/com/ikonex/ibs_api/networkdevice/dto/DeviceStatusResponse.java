package com.ikonex.ibs_api.networkdevice.dto;

import java.util.List;
import java.util.Map;
import java.time.LocalDateTime;

public class DeviceStatusResponse {
    private Long deviceId;
    private String name;
    private String ipAddress;
    private String deviceType; 
    private boolean online;
    private boolean apiAuthenticated;
    private String healthDetail;
    private LocalDateTime lastCheckedAt;
    private LocalDateTime lastSeenAt;
    private String identity;
    private String version;
    private String uptime;
    private String cpuLoad;
    private String freeMemory;
    private String totalMemory;
    
    private List<Map<String, String>> interfaces;
    private List<Map<String, String>> neighbors;

    private Double wanRxMbps = 0.0;
    private Double wanTxMbps = 0.0;
    private Double lanRxMbps = 0.0;
    private Double lanTxMbps = 0.0;
    
    public Long getDeviceId() { return deviceId; }
    public void setDeviceId(Long deviceId) { this.deviceId = deviceId; }
    
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    
    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }
    
    public String getDeviceType() { return deviceType; }
    public void setDeviceType(String deviceType) { this.deviceType = deviceType; }
    
    public boolean isOnline() { return online; }
    public void setOnline(boolean online) { this.online = online; }
    public boolean isApiAuthenticated() { return apiAuthenticated; }
    public void setApiAuthenticated(boolean apiAuthenticated) { this.apiAuthenticated = apiAuthenticated; }
    public String getHealthDetail() { return healthDetail; }
    public void setHealthDetail(String healthDetail) { this.healthDetail = healthDetail; }
    public LocalDateTime getLastCheckedAt() { return lastCheckedAt; }
    public void setLastCheckedAt(LocalDateTime lastCheckedAt) { this.lastCheckedAt = lastCheckedAt; }
    public LocalDateTime getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(LocalDateTime lastSeenAt) { this.lastSeenAt = lastSeenAt; }
    
    public String getIdentity() { return identity; }
    public void setIdentity(String identity) { this.identity = identity; }
    
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    
    public String getUptime() { return uptime; }
    public void setUptime(String uptime) { this.uptime = uptime; }
    
    public String getCpuLoad() { return cpuLoad; }
    public void setCpuLoad(String cpuLoad) { this.cpuLoad = cpuLoad; }
    
    public String getFreeMemory() { return freeMemory; }
    public void setFreeMemory(String freeMemory) { this.freeMemory = freeMemory; }
    
    public String getTotalMemory() { return totalMemory; }
    public void setTotalMemory(String totalMemory) { this.totalMemory = totalMemory; }
    
    public List<Map<String, String>> getInterfaces() { return interfaces; }
    public void setInterfaces(List<Map<String, String>> interfaces) { this.interfaces = interfaces; }

    public List<Map<String, String>> getNeighbors() { return neighbors; }
    public void setNeighbors(List<Map<String, String>> neighbors) { this.neighbors = neighbors; }

    public Double getWanRxMbps() { return wanRxMbps; }
    public void setWanRxMbps(Double wanRxMbps) { this.wanRxMbps = wanRxMbps; }

    public Double getWanTxMbps() { return wanTxMbps; }
    public void setWanTxMbps(Double wanTxMbps) { this.wanTxMbps = wanTxMbps; }

    public Double getLanRxMbps() { return lanRxMbps; }
    public void setLanRxMbps(Double lanRxMbps) { this.lanRxMbps = lanRxMbps; }

    public Double getLanTxMbps() { return lanTxMbps; }
    public void setLanTxMbps(Double lanTxMbps) { this.lanTxMbps = lanTxMbps; }
}
