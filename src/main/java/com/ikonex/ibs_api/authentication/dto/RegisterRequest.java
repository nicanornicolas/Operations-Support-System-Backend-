package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;

@Data
public class RegisterRequest {

    private String username;
    private String password;
    private String role;

    private String fname;
    private String middleName;
    private String otherName;

    private String email;
    private String phoneNumber;
}