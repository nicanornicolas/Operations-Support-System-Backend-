package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;

@Data
public class LoginRequest {

    private String username;
    private String password;
    /** Company code from the sign-in page. When given, an account of another company is refused like a wrong password. */
    private String organisation;
}