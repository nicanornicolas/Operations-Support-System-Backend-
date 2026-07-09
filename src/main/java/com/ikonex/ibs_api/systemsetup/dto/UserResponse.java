package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class UserResponse {
    private Long idxno;
    private String username;
    private String userId;
    private String role;
    private LocalDateTime createdAt;
    private Boolean isActive;
    private String fname;
    private String middleName;
    private String otherName;
    private String fullName;
    private String email;
    private String phoneNumber;
    private Boolean canLogin;
    private String stationId;
    private String companyId;
}