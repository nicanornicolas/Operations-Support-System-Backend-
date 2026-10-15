package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;

@Data
public class SignInCodeRequest {
    private String username;
    private String code;
}
