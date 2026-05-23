package com.ikonex.ibs_api.networkdiscovery.dto;

import lombok.Data;

@Data
public class FinalizeRouterRequest {

    private String routerName;

    private String serviceMode;

    private Boolean requiresAuthentication;

    private String routerUsername;

    private String routerPassword;

    private Boolean hotspotEnabled;

    private Boolean pppoeEnabled;

    private Boolean freeInternet;

    private Boolean monitoringEnabled;
}