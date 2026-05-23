package com.ikonex.ibs_api.networkdevice.dto;

public class WireGuardRegisterRequest {

    private String publicKey;   
    private String deviceName;   
    private String vpnDnsName;   
    private Integer vpnPort;     
    
    private String username;     
    private String password;    
 
    private String site;
    private String region;
    private String location;
    private Integer maxSessions;
    private String description;

    public String getPublicKey() { return publicKey; }
    public void setPublicKey(String publicKey) { this.publicKey = publicKey; }

    public String getDeviceName() { return deviceName; }
    public void setDeviceName(String deviceName) { this.deviceName = deviceName; }

    public String getVpnDnsName() { return vpnDnsName; }
    public void setVpnDnsName(String vpnDnsName) { this.vpnDnsName = vpnDnsName; }

    public Integer getVpnPort() { return vpnPort; }
    public void setVpnPort(Integer vpnPort) { this.vpnPort = vpnPort; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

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
}