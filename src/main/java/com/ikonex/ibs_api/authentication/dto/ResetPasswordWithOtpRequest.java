package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;


@Data
public class ResetPasswordWithOtpRequest {
    private String email;
    private String otp;
    private String newPassword;
}