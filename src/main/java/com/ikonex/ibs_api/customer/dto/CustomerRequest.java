package com.ikonex.ibs_api.customer.dto;

import lombok.Data;

@Data
public class CustomerRequest {

    // ── users table ──────────────────────────────────────────────
    private String username;
    private String password;
    private String firstname;
    private String lname;        // maps to other_name (last name)
    private String email;
    private String phoneNumber;

    private Boolean isActive;
    private Boolean canLogin;    // stored as isActive on User (canLogin == isActive here)

    // ── subscribers table ────────────────────────────────────────
    private String acno;
    private String accesspoint;
    private String ip;
    private String packageName;
    private String custtype;
    private Boolean isSubActive;
}
