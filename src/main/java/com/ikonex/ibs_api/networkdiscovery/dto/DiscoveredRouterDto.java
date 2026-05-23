package com.ikonex.ibs_api.networkdiscovery.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class DiscoveredRouterDto {

    private String ipAddress;
    private String macAddress;
    private String interfaceName;
    private String hostname;
    private String routerType;
}