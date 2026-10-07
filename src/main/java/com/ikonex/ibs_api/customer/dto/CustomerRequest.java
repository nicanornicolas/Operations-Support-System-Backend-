package com.ikonex.ibs_api.customer.dto;

import lombok.Data;

@Data
public class CustomerRequest {

    private String username;
    private String password;

    private String firstname;
    private String lname;

    private String email;
    private String phoneNumber;

    private Boolean isActive;
    private Boolean canLogin;

    private String acno;
    private String packageName;

    private String custtype;
    private Boolean isSubActive;

    private Integer duration;
    private String unit;

    private String stationId;
    private String companyId;
    /** Serving MikroTik router. When given, the customer also gets a PPPoE account on it. */
    private Long networkDeviceId;
}