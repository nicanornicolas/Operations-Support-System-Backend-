package com.ikonex.ibs_api.networkdevice.dto;

public class SavedDeviceResponse {
    private Long id;
    private String macAddress;
    private String deviceName;
    private String deviceType;
    private String lastUsedAt;
    private Integer timesUsed;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getMacAddress() { return macAddress; }
    public void setMacAddress(String mac) { this.macAddress = mac; }
    public String getDeviceName() { return deviceName; }
    public void setDeviceName(String name) { this.deviceName = name; }
    public String getDeviceType() { return deviceType; }
    public void setDeviceType(String type) { this.deviceType = type; }
    public String getLastUsedAt() { return lastUsedAt; }
    public void setLastUsedAt(String lastUsedAt) { this.lastUsedAt = lastUsedAt; }
    public Integer getTimesUsed() { return timesUsed; }
    public void setTimesUsed(Integer timesUsed) { this.timesUsed = timesUsed; }
}