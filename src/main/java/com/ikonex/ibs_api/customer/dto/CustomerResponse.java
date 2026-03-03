package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Builder
public class CustomerResponse {
    private Long idxno;
    private String username;
    private String firstname;
    private String lname;
    private String fullName;
    private String email;
    private String phoneNumber;
    private String acno;
    private String accesspoint;
    private String ip;
    private String packageName;
    private String custtype;
    private String role;
    private String roleId;
    private Boolean isActive;
    private Boolean isSubActive;
    private Boolean canLogin;
    private LocalDateTime dateCreated;
    private LocalDateTime lastActiveDate;
}