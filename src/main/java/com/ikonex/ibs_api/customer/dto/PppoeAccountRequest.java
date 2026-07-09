package com.ikonex.ibs_api.customer.dto;
import lombok.Data;
import java.util.UUID;

@Data
public class PppoeAccountRequest {
    private UUID customerId;
    private String username;
    private String password;
    private UUID routerId;
    private Long networkDeviceId;
    private String routerIp;
    private String physicalLocation;
    private String routerUsername;
    private String routerPassword;

    private String stationId;
    private String companyId;
}
