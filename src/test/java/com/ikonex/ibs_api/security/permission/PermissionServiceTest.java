package com.ikonex.ibs_api.security.permission;

import com.ikonex.ibs_api.systemsetup.entity.MenuItem;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.entity.RoleMenuPermission;
import com.ikonex.ibs_api.systemsetup.repository.MenuItemRepository;
import com.ikonex.ibs_api.systemsetup.repository.RoleMenuPermissionRepository;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PermissionServiceTest {

    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final MenuItemRepository menuItemRepository = mock(MenuItemRepository.class);
    private final RoleMenuPermissionRepository permissionRepository = mock(RoleMenuPermissionRepository.class);

    private PermissionService service() {
        return new PermissionService(roleRepository, menuItemRepository, permissionRepository);
    }

    private void stubInvestorWithFlags(boolean view, boolean create, boolean edit, boolean delete) {
        when(roleRepository.findByRoleCode("04"))
                .thenReturn(Optional.of(Role.builder().idxno(4L).roleCode("04").name("INVESTOR").build()));
        when(menuItemRepository.findByPermissionKey("SYSTEM_USERS"))
                .thenReturn(Optional.of(MenuItem.builder().idxno(36L).permissionKey("SYSTEM_USERS").build()));
        when(permissionRepository.findByRoleIdAndMenuItemId(4L, 36L))
                .thenReturn(Optional.of(RoleMenuPermission.builder()
                        .roleId(4L).menuItemId(36L)
                        .canView(view).canCreate(create).canEdit(edit).canDelete(delete)
                        .build()));
    }

    @Test
    void rawCodeAliasAndPrefixedAliasConverge() {
        stubInvestorWithFlags(true, false, false, false);

        assertTrue(service().hasPermission("04", "SYSTEM_USERS", Action.VIEW));
        assertTrue(service().hasPermission("INVESTOR", "SYSTEM_USERS", Action.VIEW));
        assertTrue(service().hasPermission("ROLE_INVESTOR", "SYSTEM_USERS", Action.VIEW));
    }

    @Test
    void eachActionReadsItsOwnFlag() {
        stubInvestorWithFlags(true, false, true, false);

        PermissionService service = service();
        assertTrue(service.hasPermission("04", "SYSTEM_USERS", Action.VIEW));
        assertFalse(service.hasPermission("04", "SYSTEM_USERS", Action.CREATE));
        assertTrue(service.hasPermission("04", "SYSTEM_USERS", Action.EDIT));
        assertFalse(service.hasPermission("04", "SYSTEM_USERS", Action.DELETE));
    }

    @Test
    void missingPermissionRowIsDenied() {
        when(roleRepository.findByRoleCode("04"))
                .thenReturn(Optional.of(Role.builder().idxno(4L).roleCode("04").build()));
        when(menuItemRepository.findByPermissionKey("SYSTEM_USERS"))
                .thenReturn(Optional.of(MenuItem.builder().idxno(36L).build()));
        when(permissionRepository.findByRoleIdAndMenuItemId(4L, 36L)).thenReturn(Optional.empty());

        assertFalse(service().hasPermission("04", "SYSTEM_USERS", Action.VIEW));
    }

    @Test
    void unknownRoleOrMenuIsDenied() {
        stubInvestorWithFlags(true, true, true, true);

        assertFalse(service().hasPermission("NOT_A_ROLE", "SYSTEM_USERS", Action.VIEW));
        when(menuItemRepository.findByPermissionKey("SYSTEM_USERS")).thenReturn(Optional.empty());
        assertFalse(service().hasPermission("04", "SYSTEM_USERS", Action.VIEW));
    }

    @Test
    void autoActionAndBlankInputsAreDenied() {
        stubInvestorWithFlags(true, true, true, true);

        assertFalse(service().hasPermission("04", "SYSTEM_USERS", Action.AUTO));
        assertFalse(service().hasPermission(null, "SYSTEM_USERS", Action.VIEW));
        assertFalse(service().hasPermission("04", null, Action.VIEW));
    }
}
