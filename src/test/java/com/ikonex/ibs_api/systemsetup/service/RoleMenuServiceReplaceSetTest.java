package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.systemsetup.dto.RoleMenuPermissionRequest;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.entity.RoleMenuPermission;
import com.ikonex.ibs_api.systemsetup.repository.MenuItemRepository;
import com.ikonex.ibs_api.systemsetup.repository.RoleMenuPermissionRepository;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RB-0.6 — {@code savePermission} must replace the set: a toggle omitted from the request
 * is deleted, so removed permissions do not survive in {@code role_menu_permissions}.
 */
class RoleMenuServiceReplaceSetTest {

    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final MenuItemRepository menuRepository = mock(MenuItemRepository.class);
    private final RoleMenuPermissionRepository permissionRepository = mock(RoleMenuPermissionRepository.class);

    private RoleMenuService service() {
        return new RoleMenuService(roleRepository, menuRepository, permissionRepository,
                mock(com.ikonex.ibs_api.security.permission.RbacCacheEvictor.class));
    }

    @Test
    void removedTogglesAreDeletedAndSurvivorsUpserted() {
        Role role = Role.builder().idxno(7L).roleCode("03").name("FINANCE_MANAGER").build();
        when(roleRepository.findByRoleCode("03")).thenReturn(Optional.of(role));
        when(permissionRepository.findByRoleId(7L)).thenReturn(List.of(
                permission(7L, 100L, true),
                permission(7L, 200L, true)));

        RoleMenuPermissionRequest request = new RoleMenuPermissionRequest();
        request.setPermissions(List.of(menuPermission(100L, true)));

        service().savePermission("03", request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RoleMenuPermission>> deleted = ArgumentCaptor.forClass(List.class);
        verify(permissionRepository).deleteAll(deleted.capture());
        assertEquals(1, deleted.getValue().size());
        assertEquals(200L, deleted.getValue().get(0).getMenuItemId());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RoleMenuPermission>> saved = ArgumentCaptor.forClass(List.class);
        verify(permissionRepository).saveAll(saved.capture());
        assertEquals(1, saved.getValue().size());
        assertEquals(100L, saved.getValue().get(0).getMenuItemId());
    }

    @Test
    void emptyRequestDeletesEveryExistingToggle() {
        Role role = Role.builder().idxno(7L).roleCode("03").name("FINANCE_MANAGER").build();
        when(roleRepository.findByRoleCode("03")).thenReturn(Optional.of(role));
        when(permissionRepository.findByRoleId(7L)).thenReturn(List.of(permission(7L, 100L, true)));

        RoleMenuPermissionRequest request = new RoleMenuPermissionRequest();
        request.setPermissions(List.of());

        service().savePermission("03", request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RoleMenuPermission>> deleted = ArgumentCaptor.forClass(List.class);
        verify(permissionRepository).deleteAll(deleted.capture());
        assertTrue(deleted.getValue().stream().anyMatch(p -> p.getMenuItemId().equals(100L)));
        verify(permissionRepository).saveAll(List.of());
    }

    private static RoleMenuPermission permission(Long roleId, Long menuItemId, boolean canView) {
        return RoleMenuPermission.builder()
                .roleId(roleId).menuItemId(menuItemId).canView(canView)
                .canCreate(false).canEdit(false).canDelete(false)
                .build();
    }

    private static RoleMenuPermissionRequest.MenuPermission menuPermission(Long menuItemId, boolean canView) {
        RoleMenuPermissionRequest.MenuPermission p = new RoleMenuPermissionRequest.MenuPermission();
        p.setMenuItemId(menuItemId);
        p.setCanView(canView);
        p.setCanCreate(false);
        p.setCanEdit(false);
        p.setCanDelete(false);
        return p;
    }
}
