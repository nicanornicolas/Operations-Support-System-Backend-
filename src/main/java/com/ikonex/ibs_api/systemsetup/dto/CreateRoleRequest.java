package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Data;

@Data
public class CreateRoleRequest {
    private String roleCode;
    private String name;
    private String description;
}