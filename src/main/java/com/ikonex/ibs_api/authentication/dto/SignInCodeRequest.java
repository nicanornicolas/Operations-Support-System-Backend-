package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;

@Data
public class SignInCodeRequest {
    /** The identifier typed at sign-in (username, email or phone) or the stored username from the first step. */
    private String username;
    private String code;
    /** Optional: the role the first step answered with. "SYSADMIN" sends the code to the platform-administrator check. */
    private String role;
}
