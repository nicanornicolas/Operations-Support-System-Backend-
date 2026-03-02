package com.ikonex.ibs_api.systemsetup.entity;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "role_menu_permissions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@IdClass(RoleMenuPermissionId.class)
public class RoleMenuPermission {

    @Id
    @Column(name = "role_id")
    private Long roleId;

    @Id
    @Column(name = "menu_item_id")
    private Long menuItemId;

    private Boolean canView = true;
    private Boolean canCreate = false;
    private Boolean canEdit = false;
    private Boolean canDelete = false;
}