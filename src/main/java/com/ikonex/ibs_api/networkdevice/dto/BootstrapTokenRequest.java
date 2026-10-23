package com.ikonex.ibs_api.networkdevice.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Registers a router for zero-touch provisioning. Only the name and the acknowledgement are
 * required: the tunnel address, the API account and the SNMP community are issued by the
 * platform. {@code ipAddress} is accepted for older clients and ignored; a router is always
 * reached at its tunnel address.
 */
public class BootstrapTokenRequest {
    @NotBlank @Size(max = 64)
    @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9 ._-]*$", message = "identity may contain letters, numbers, spaces, dots, dashes and underscores")
    private String identity;
    private String ipAddress;
    @Size(max = 100) private String apiUsername;
    @Size(max = 200) private String apiPassword;
    @Size(max = 100) private String snmpCommunity;
    @NotNull(message = "acknowledgeDestructiveReset is required")
    @AssertTrue(message = "acknowledgeDestructiveReset must be true") private Boolean acknowledgeDestructiveReset;
    private Long stationIdxno;
    /**
     * Optional. The router uses whatever interface it fetched the command over as its internet
     * (Ethernet, SFP, VLAN, PPPoE or LTE). When given, the router stops without changing
     * anything unless its internet uses this interface.
     */
    @Pattern(regexp = "^[A-Za-z0-9._-]{1,32}$", message = "wanInterface is not a valid interface name")
    private String wanInterface;
    /**
     * Optional ports (for example ether7, ether8) that hand the internet on to another router:
     * each gets its own routed link with an address for the next router, and stays out of the
     * customer bridge.
     */
    @jakarta.validation.constraints.Size(max = 4, message = "at most 4 downstream ports")
    private java.util.List<@Pattern(regexp = "^[A-Za-z0-9._-]{1,32}$", message = "downstream port is not a valid interface name") String> downlinkInterfaces;
    private Boolean hotspotEnabled;
    private Boolean pppoeEnabled;
    private String companyCode, location, region, stationId, site, description;
    public String getIdentity() { return identity; } public void setIdentity(String v) { identity=v; }
    public String getIpAddress() { return ipAddress; } public void setIpAddress(String v) { ipAddress=v; }
    public String getApiUsername() { return apiUsername; } public void setApiUsername(String v) { apiUsername=v; }
    public String getApiPassword() { return apiPassword; } public void setApiPassword(String v) { apiPassword=v; }
    public String getSnmpCommunity() { return snmpCommunity; } public void setSnmpCommunity(String v) { snmpCommunity=v; }
    public Boolean getAcknowledgeDestructiveReset() { return acknowledgeDestructiveReset; } public void setAcknowledgeDestructiveReset(Boolean v) { acknowledgeDestructiveReset=v; }
    public Long getStationIdxno() { return stationIdxno; } public void setStationIdxno(Long v) { stationIdxno=v; }
    public String getWanInterface() { return wanInterface; } public void setWanInterface(String v) { wanInterface=v; }
    public java.util.List<String> getDownlinkInterfaces() { return downlinkInterfaces; } public void setDownlinkInterfaces(java.util.List<String> v) { downlinkInterfaces=v; }
    public Boolean getHotspotEnabled() { return hotspotEnabled; } public void setHotspotEnabled(Boolean v) { hotspotEnabled=v; }
    public Boolean getPppoeEnabled() { return pppoeEnabled; } public void setPppoeEnabled(Boolean v) { pppoeEnabled=v; }
    public String getCompanyCode() { return companyCode; } public void setCompanyCode(String v) { companyCode=v; }
    public String getLocation() { return location; } public void setLocation(String v) { location=v; }
    public String getRegion() { return region; } public void setRegion(String v) { region=v; }
    public String getStationId() { return stationId; } public void setStationId(String v) { stationId=v; }
    public String getSite() { return site; } public void setSite(String v) { site=v; }
    public String getDescription() { return description; } public void setDescription(String v) { description=v; }
}
