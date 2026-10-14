package com.ikonex.ibs_api.authentication.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AuthResponse {

    private String username;
    private String role;
    private String token;
    /** True when the password was accepted and an emailed sign-in code must be entered next; no token yet. */
    private Boolean codeRequired;
}