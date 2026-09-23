package com.ikonex.ibs_api.networkdevice.dto;

import lombok.Data;

@Data
public class UpdateDeviceRequest {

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

    private String stationId;
    private String companyId;
    private String coaSecret;
}
