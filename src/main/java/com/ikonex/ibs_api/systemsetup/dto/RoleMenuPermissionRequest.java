package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Data;
import java.util.List;

@Data
public class RoleMenuPermissionRequest {
    private List<MenuPermission> permissions;

    @Data
    public static class MenuPermission {
        private Long menuItemId;
        private Boolean canView;
        private Boolean canCreate;
        private Boolean canEdit;
        private Boolean canDelete;
    }
}