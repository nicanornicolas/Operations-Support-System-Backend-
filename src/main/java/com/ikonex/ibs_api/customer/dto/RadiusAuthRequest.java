package com.ikonex.ibs_api.customer.dto;

import lombok.Data;

@Data
public class RadiusAuthRequest {
    private String username;
    private String password;
    private String nasIpAddress;
    private String routerIp;
}
