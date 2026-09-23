package com.ikonex.ibs_api.networkdevice.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public class BootstrapTokenRequest {
    @NotBlank private String identity;
    @NotBlank private String ipAddress;
    @NotBlank private String apiUsername;
    @NotBlank private String apiPassword;
    @NotBlank private String snmpCommunity;
    @NotNull(message = "acknowledgeDestructiveReset is required")
    @AssertTrue(message = "acknowledgeDestructiveReset must be true") private Boolean acknowledgeDestructiveReset;
    private String companyCode, location, region, stationId, site, description;
    public String getIdentity() { return identity; } public void setIdentity(String v) { identity=v; }
    public String getIpAddress() { return ipAddress; } public void setIpAddress(String v) { ipAddress=v; }
    public String getApiUsername() { return apiUsername; } public void setApiUsername(String v) { apiUsername=v; }
    public String getApiPassword() { return apiPassword; } public void setApiPassword(String v) { apiPassword=v; }
    public String getSnmpCommunity() { return snmpCommunity; } public void setSnmpCommunity(String v) { snmpCommunity=v; }
    public Boolean getAcknowledgeDestructiveReset() { return acknowledgeDestructiveReset; } public void setAcknowledgeDestructiveReset(Boolean v) { acknowledgeDestructiveReset=v; }
    public String getCompanyCode() { return companyCode; } public void setCompanyCode(String v) { companyCode=v; }
    public String getLocation() { return location; } public void setLocation(String v) { location=v; }
    public String getRegion() { return region; } public void setRegion(String v) { region=v; }
    public String getStationId() { return stationId; } public void setStationId(String v) { stationId=v; }
    public String getSite() { return site; } public void setSite(String v) { site=v; }
    public String getDescription() { return description; } public void setDescription(String v) { description=v; }
}
