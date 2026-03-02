package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.*;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RoleMenuPermissionRepository
        extends JpaRepository<RoleMenuPermission, RoleMenuPermissionId> {

    List<RoleMenuPermission> findByRoleId(Long roleId);
}