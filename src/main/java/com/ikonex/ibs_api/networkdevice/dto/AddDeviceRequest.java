package com.ikonex.ibs_api.networkdevice.dto;

public class AddDeviceRequest {

    private String name;
    private String ipAddress;
    private Integer port;

    private String deviceType; 

    private String username;
    private String password;

    private String snmpCommunity;
    private String snmpVersion;

    private String site;
    private String region;
    private String location;

    private Integer maxSessions;

    private String description;

    private String wireguardPublicKey;

    private String stationId;
    private String companyId;
    private String coaSecret;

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

    public String getStationId() { return stationId; }
    public void setStationId(String stationId) { this.stationId = stationId; }

    public String getCompanyId() { return companyId; }
    public void setCompanyId(String companyId) { this.companyId = companyId; }

    public String getCoaSecret() { return coaSecret; }
    public void setCoaSecret(String coaSecret) { this.coaSecret = coaSecret; }
}
