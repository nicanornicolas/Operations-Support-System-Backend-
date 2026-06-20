package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;

@Data
public class SysAdminOtpVerifyRequest
{
    private String username;
    private String otp;
}