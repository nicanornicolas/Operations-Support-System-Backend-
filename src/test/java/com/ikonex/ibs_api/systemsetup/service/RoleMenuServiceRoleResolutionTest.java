package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.systemsetup.dto.RoleMenuResponse;
import com.ikonex.ibs_api.systemsetup.entity.MenuItem;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.entity.RoleMenuPermission;
import com.ikonex.ibs_api.systemsetup.repository.MenuItemRepository;
import com.ikonex.ibs_api.systemsetup.repository.RoleMenuPermissionRepository;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RB-1.2 — raw session role codes and aliases resolve to the same menu set, and an
 * unresolvable label returns an empty list (200) rather than throwing/404.
 */
class RoleMenuServiceRoleResolutionTest {

    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final MenuItemRepository menuRepository = mock(MenuItemRepository.class);
    private final RoleMenuPermissionRepository permissionRepository = mock(RoleMenuPermissionRepository.class);

    private RoleMenuService service() {
        return new RoleMenuService(roleRepository, menuRepository, permissionRepository,
                mock(com.ikonex.ibs_api.security.permission.RbacCacheEvictor.class));
    }

    @Test
    void rawCodeAliasAndRolePrefixedAliasReturnTheSameSet() {
        Role investor = Role.builder().idxno(4L).roleCode("04").name("INVESTOR").build();
        when(roleRepository.findByRoleCode("04")).thenReturn(Optional.of(investor));
        when(menuRepository.findByIsActiveTrueOrderBySortOrderAsc()).thenReturn(List.of(
                MenuItem.builder().idxno(1L).parentId(0L).label("Dashboard").route("/dashboard").sortOrder(1).build()));
        when(permissionRepository.findByRoleId(4L)).thenReturn(List.of(
                RoleMenuPermission.builder().roleId(4L).menuItemId(1L).canView(true).build()));

        List<RoleMenuResponse> byCode = service().getMenusByRoleCode("04");
        List<RoleMenuResponse> byAlias = service().getMenusByRoleCode("INVESTOR");
        List<RoleMenuResponse> byRoleAlias = service().getMenusByRoleCode("ROLE_INVESTOR");

        assertEquals(List.of("/dashboard"), routes(byCode));
        assertEquals(routes(byCode), routes(byAlias));
        assertEquals(routes(byCode), routes(byRoleAlias));
        assertTrue(byCode.get(0).getCanView());
    }

    @Test
    void unknownRoleReturnsEmptyList() {
        List<RoleMenuResponse> result = service().getMenusByRoleCode("NOT_A_ROLE");

        assertTrue(result.isEmpty());
    }

    @Test
    void knownCodeWithoutARoleRowReturnsEmptyList() {
        when(roleRepository.findByRoleCode("04")).thenReturn(Optional.empty());

        assertTrue(service().getMenusByRoleCode("INVESTOR").isEmpty());
    }

    private static List<String> routes(List<RoleMenuResponse> menus) {
        return menus.stream().map(RoleMenuResponse::getRoute).toList();
    }
}
