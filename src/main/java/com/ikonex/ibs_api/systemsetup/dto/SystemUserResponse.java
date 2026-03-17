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
    private String role;            // role code
    private String roleName;        // from roles table
    private String roleDescription; // from roles table
    private String fname;
    private String middleName;
    private String otherName;
    private String fullName;
    private String email;
    private String phoneNumber;
    private Boolean isactive;
    private Boolean canLogin;
    private LocalDateTime createdAt;
}