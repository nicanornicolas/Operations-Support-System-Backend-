package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Data;

@Data
public class UpdateRoleRequest {

    private String roleCode;
    private String name;
    private String description;
}