package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class CustomerResponse {

    // ── from users ───────────────────────────────────────────────
    private Long userIdxno;
    private String username;
    private String firstname;
    private String lname;
    private String fullName;
    private String email;
    private String phoneNumber;
    private String role;
    private Boolean isActive;
    private Boolean canLogin;
    private LocalDateTime createdAt;

    // ── from subscribers ─────────────────────────────────────────
    private Long subscriberIdxno;
    private String acno;
    private String accesspoint;
    private String ip;
    private String packageName;
    private String custtype;
    private Boolean isSubActive;
    private LocalDateTime lastActiveDate;
}
