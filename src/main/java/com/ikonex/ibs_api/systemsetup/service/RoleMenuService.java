package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.security.permission.RbacCacheEvictor;
import com.ikonex.ibs_api.systemsetup.dto.*;
import com.ikonex.ibs_api.systemsetup.entity.*;
import com.ikonex.ibs_api.systemsetup.repository.*;
import com.ikonex.ibs_api.systemsetup.RoleKeys;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class RoleMenuService {

    private final RoleRepository roleRepository;
    private final MenuItemRepository menuRepository;
    private final RoleMenuPermissionRepository permissionRepository;
    private final RbacCacheEvictor rbacCacheEvictor;

    /**
     * One role-resolution path for both the GET and POST {@code {roleCode}} endpoints:
     * resolve raw session labels/aliases through the registry, then fall back to the raw
     * stored code so custom (non-registry) roles stay addressable.
     */
    private Optional<Role> findRole(String roleCode) {
        Optional<Role> resolved = RoleKeys.codeFor(roleCode)
                .flatMap(roleRepository::findByRoleCode);
        if (resolved.isPresent()) {
            return resolved;
        }
        return roleRepository.findByRoleCode(roleCode);
    }

    public List<RoleMenuResponse> getMenusByRoleCode(String roleCode) {

        // The frontend sends the raw session role ("03", "FINANCE_MANAGER", "ROLE_03").
        // Unknown or unresolvable labels yield an empty list (200), never a 404, so the
        // nav can fail closed without a redirect loop.
        Optional<Role> resolved = findRole(roleCode);
        if (resolved.isEmpty()) {
            return Collections.emptyList();
        }
        Role role = resolved.get();

        List<MenuItem> menus =
                menuRepository.findByIsActiveTrueOrderBySortOrderAsc();

        List<RoleMenuPermission> permissions =
                permissionRepository.findByRoleId(role.getIdxno());

        Map<Long, RoleMenuPermission> permissionMap =
                permissions.stream()
                        .collect(Collectors.toMap(
                                RoleMenuPermission::getMenuItemId,
                                p -> p
                        ));

        Map<Long, List<MenuItem>> grouped =
                menus.stream()
                        .collect(Collectors.groupingBy(
                                m -> m.getParentId() == null ? 0L : m.getParentId()
                        ));

        List<MenuItem> roots = grouped.get(0L);
        if (roots == null) return Collections.emptyList();

        return roots.stream()
                .map(root -> buildTree(root, grouped, permissionMap))
                .toList();
    }

    private RoleMenuResponse buildTree(
            MenuItem menu,
            Map<Long, List<MenuItem>> grouped,
            Map<Long, RoleMenuPermission> permissionMap
    ) {

        RoleMenuPermission perm = permissionMap.get(menu.getIdxno());
        List<MenuItem> children = grouped.get(menu.getIdxno());

        return RoleMenuResponse.builder()
                .label(menu.getLabel())
                .route(menu.getRoute())
                .icon(menu.getIcon())
                .sortOrder(menu.getSortOrder())
                .canView(perm != null && Boolean.TRUE.equals(perm.getCanView()))
                .canCreate(perm != null && Boolean.TRUE.equals(perm.getCanCreate()))
                .canEdit(perm != null && Boolean.TRUE.equals(perm.getCanEdit()))
                .canDelete(perm != null && Boolean.TRUE.equals(perm.getCanDelete()))
                .children(children == null
                        ? Collections.emptyList()
                        : children.stream()
                            .map(child -> buildTree(child, grouped, permissionMap))
                            .toList())
                .build();
    }

    
    @Transactional
    public void savePermission(String roleCode, RoleMenuPermissionRequest request) {

        // Same resolution as the GET path, so an alias label valid on GET is valid here.
        Role role = findRole(roleCode)
                .orElseThrow(() -> new ApiException("Role not found", HttpStatus.NOT_FOUND));

        List<RoleMenuPermissionRequest.MenuPermission> incoming =
                request.getPermissions() == null ? List.of() : request.getPermissions();

        Set<Long> incomingMenuIds = incoming.stream()
                .map(RoleMenuPermissionRequest.MenuPermission::getMenuItemId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        requireSysadminKeepsAccessControl(role, incoming);

        // Replace-set: a toggle removed from the request must be deleted, not left behind.
        List<RoleMenuPermission> removed = permissionRepository.findByRoleId(role.getIdxno())
                .stream()
                .filter(p -> !incomingMenuIds.contains(p.getMenuItemId()))
                .toList();
        if (!removed.isEmpty()) {
            permissionRepository.deleteAll(removed);
        }

        List<RoleMenuPermission> permissions = incoming.stream()
                .filter(p -> p.getMenuItemId() != null)
                .map(p -> RoleMenuPermission.builder()
                        .roleId(role.getIdxno())
                        .menuItemId(p.getMenuItemId())
                        .canView(p.getCanView())
                        .canCreate(p.getCanCreate())
                        .canEdit(p.getCanEdit())
                        .canDelete(p.getCanDelete())
                        .build())
                .collect(Collectors.toList());

        permissionRepository.saveAll(permissions);

        // Invalidate cached decisions only once this transaction commits.
        rbacCacheEvictor.evictAfterCommit();
    }

    /**
     * Access Control is the only screen where menus are given back, so SYSADMIN may not take
     * it away from itself: without view and edit on it every platform administrator is locked
     * out of the screen and only a database change restores it.
     */
    private void requireSysadminKeepsAccessControl(Role role, List<RoleMenuPermissionRequest.MenuPermission> incoming) {
        if (!"SYSADMIN".equalsIgnoreCase(role.getRoleCode())) {
            return;
        }
        Long accessMenuId = menuRepository.findByPermissionKey("SYSTEM_ACCESS").map(MenuItem::getIdxno).orElse(null);
        if (accessMenuId == null) {
            return;
        }
        boolean kept = incoming.stream().anyMatch(p -> accessMenuId.equals(p.getMenuItemId())
                && Boolean.TRUE.equals(p.getCanView()) && Boolean.TRUE.equals(p.getCanEdit()));
        if (!kept) {
            throw new ApiException("SYSADMIN must keep View and Edit on Access Control, or no one could change "
                    + "menus again. Tick them and save.", HttpStatus.BAD_REQUEST);
        }
    }
}
