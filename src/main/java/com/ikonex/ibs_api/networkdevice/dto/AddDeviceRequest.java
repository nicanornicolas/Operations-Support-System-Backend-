package com.ikonex.ibs_api.networkdevice.dto;

public class AddDeviceRequest {

    // BASIC
    private String name;
    private String ipAddress;
    private Integer port;

    // TYPE (IMPORTANT)
    private String deviceType; // MIKROTIK / SWITCH / ROUTER

    // AUTH (for MikroTik)
    private String username;
    private String password;

    // SNMP (for switches)
    private String snmpCommunity;
    private String snmpVersion;

    // LOCATION
    private String site;
    private String region;
    private String location;

    // CAPACITY
    private Integer maxSessions;

    // META
    private String description;

    // WIREGUARD (MikroTik only)
    private String wireguardPublicKey;

    // ───── GETTERS & SETTERS ─────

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

    public Integer getMaxSessions() { return maxSessions; }
    public void setMaxSessions(Integer maxSessions) { this.maxSessions = maxSessions; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getWireguardPublicKey() { return wireguardPublicKey; }
    public void setWireguardPublicKey(String wireguardPublicKey) { this.wireguardPublicKey = wireguardPublicKey; }
}