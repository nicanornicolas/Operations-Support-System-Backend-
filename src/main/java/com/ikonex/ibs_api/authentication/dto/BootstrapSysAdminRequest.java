package com.ikonex.ibs_api.authentication.dto;

import lombok.Data;

@Data
public class BootstrapSysAdminRequest {
    private String email;
    private String password;
}
