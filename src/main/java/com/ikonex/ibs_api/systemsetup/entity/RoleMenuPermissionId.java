package com.ikonex.ibs_api.systemsetup.entity;

import lombok.*;

import java.io.Serializable;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class RoleMenuPermissionId implements Serializable {

    private Long roleId;
    private Long menuItemId;
}