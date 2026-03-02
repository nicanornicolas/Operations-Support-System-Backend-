package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Data;

@Data
public class RoleMenuPermissionRequest {

    private Long menuItemId;
    private Boolean canView;
    private Boolean canCreate;
    private Boolean canEdit;
    private Boolean canDelete;
}