package com.ikonex.ibs_api.security.permission;

import com.ikonex.ibs_api.systemsetup.RoleKeys;
import com.ikonex.ibs_api.systemsetup.entity.MenuItem;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.entity.RoleMenuPermission;
import com.ikonex.ibs_api.systemsetup.repository.MenuItemRepository;
import com.ikonex.ibs_api.systemsetup.repository.RoleMenuPermissionRepository;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * The single authority for "may role R do action A on menu M?".
 *
 * <p>Resolution: raw role label / alias / stored code -> {@link RoleKeys} -> stored code ->
 * role row; {@code permission_key} -> menu row; then the {@code role_menu_permissions} flag.
 * Anything missing (unknown role, unknown menu, absent row) is a deny.
 *
 * <p>The whole catalog is global here; RB-3b layers {@code tenant_role_permissions}
 * narrowing inside the same read-only transaction. Results are cached per
 * (role, menu, action); {@code RoleMenuService.savePermission} and role updates evict.
 */
@Service
@RequiredArgsConstructor
public class PermissionService {

    public static final String CACHE = "rbacPermissions";

    private final RoleRepository roleRepository;
    private final MenuItemRepository menuItemRepository;
    private final RoleMenuPermissionRepository permissionRepository;

    @Cacheable(cacheNames = CACHE, sync = true,
            key = "T(com.ikonex.ibs_api.systemsetup.RoleKeys).codeFor(#roleOrKey).orElse('?') + '|'"
                    + " + (#permissionKey == null ? '' : #permissionKey.toUpperCase()) + '|' + #action")
    @Transactional(readOnly = true)
    public boolean hasPermission(String roleOrKey, String permissionKey, Action action) {
        if (roleOrKey == null || roleOrKey.isBlank() || permissionKey == null || permissionKey.isBlank()
                || action == null || action == Action.AUTO) {
            return false;
        }
        Optional<Role> role = RoleKeys.codeFor(roleOrKey)
                .flatMap(roleRepository::findByRoleCode);
        if (role.isEmpty()) {
            return false;
        }
        Optional<MenuItem> menu = menuItemRepository.findByPermissionKey(permissionKey);
        if (menu.isEmpty()) {
            return false;
        }
        Optional<RoleMenuPermission> permission =
                permissionRepository.findByRoleIdAndMenuItemId(role.get().getIdxno(), menu.get().getIdxno());
        if (permission.isEmpty()) {
            return false;
        }
        RoleMenuPermission p = permission.get();
        return switch (action) {
            case VIEW -> Boolean.TRUE.equals(p.getCanView());
            case CREATE -> Boolean.TRUE.equals(p.getCanCreate());
            case EDIT -> Boolean.TRUE.equals(p.getCanEdit());
            case DELETE -> Boolean.TRUE.equals(p.getCanDelete());
            case AUTO -> false;
        };
    }

    /** True when {@code permissionKey} maps to a catalog row (startup assertion helper). */
    @Transactional(readOnly = true)
    public boolean menuExists(String permissionKey) {
        return permissionKey != null && !permissionKey.isBlank()
                && menuItemRepository.findByPermissionKey(permissionKey).isPresent();
    }
}
