package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.*;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RoleMenuPermissionRepository
        extends JpaRepository<RoleMenuPermission, RoleMenuPermissionId> {

    List<RoleMenuPermission> findByRoleId(Long roleId);

    Optional<RoleMenuPermission> findByRoleIdAndMenuItemId(Long roleId, Long menuItemId);
}