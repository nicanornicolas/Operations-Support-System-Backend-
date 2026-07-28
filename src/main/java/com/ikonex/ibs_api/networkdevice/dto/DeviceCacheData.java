package com.ikonex.ibs_api.networkdevice.dto;

import java.util.List;
import java.util.Map;

public class DeviceCacheData
{
    private String identity;
    private String uptime;
    private String version;
    private String cpuLoad;
    private String freeMemory;
    private String totalMemory;

    private List<Map<String,String>> interfaces;
    private List<Map<String,String>> neighbors;

    private boolean online;
    private boolean apiAuthenticated;
    private String healthDetail;

    public String getIdentity() {
        return identity;
    }

    public void setIdentity(String identity) {
        this.identity = identity;
    }

    public String getUptime() {
        return uptime;
    }

    public void setUptime(String uptime) {
        this.uptime = uptime;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getCpuLoad() {
        return cpuLoad;
    }

    public void setCpuLoad(String cpuLoad) {
        this.cpuLoad = cpuLoad;
    }

    public String getFreeMemory() {
        return freeMemory;
    }

    public void setFreeMemory(String freeMemory) {
        this.freeMemory = freeMemory;
    }

    public String getTotalMemory() {
        return totalMemory;
    }

    public void setTotalMemory(String totalMemory) {
        this.totalMemory = totalMemory;
    }

    public List<Map<String, String>> getInterfaces() {
        return interfaces;
    }

    public void setInterfaces(List<Map<String, String>> interfaces) {
        this.interfaces = interfaces;
    }

    public List<Map<String, String>> getNeighbors() {
        return neighbors;
    }

    public void setNeighbors(List<Map<String, String>> neighbors) {
        this.neighbors = neighbors;
    }

    public boolean isOnline() {
        return online;
    }

    public void setOnline(boolean online) {
        this.online = online;
    }

    public boolean isApiAuthenticated() { return apiAuthenticated; }
    public void setApiAuthenticated(boolean apiAuthenticated) { this.apiAuthenticated = apiAuthenticated; }
    public String getHealthDetail() { return healthDetail; }
    public void setHealthDetail(String healthDetail) { this.healthDetail = healthDetail; }
}
