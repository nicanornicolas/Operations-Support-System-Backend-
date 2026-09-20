package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;

@Data
public class CreateSysAdminRequest {
    private String username;
    private String email;
    private String password;
}
