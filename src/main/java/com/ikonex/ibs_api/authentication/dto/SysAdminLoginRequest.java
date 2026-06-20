package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;

@Data
public class SysAdminLoginRequest
{
    private String username;
    private String password;
}