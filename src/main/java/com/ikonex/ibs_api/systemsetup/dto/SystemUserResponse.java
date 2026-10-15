package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Builder;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Builder
public class SystemUserResponse {

    private Long idxno;
    private String username;
    private String userId;
    private String role;            
    private String roleName;      
    private String roleDescription; 
    private String fname;
    private String middleName;
    private String otherName;
    private String fullName;
    private String email;
    private String phoneNumber;
    private Boolean isactive;
    private Boolean canLogin;
    private Boolean accountLocked;
    private LocalDateTime createdAt;
    private String stationId;
    private String companyId;
    private java.util.UUID investorId;
}