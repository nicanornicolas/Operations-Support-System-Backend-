package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;


@Data
public class VerifyOtpRequest {
    private String email;
    private String otp;
}