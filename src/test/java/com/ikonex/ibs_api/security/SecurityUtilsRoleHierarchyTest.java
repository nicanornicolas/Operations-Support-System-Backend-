package com.ikonex.ibs_api.security;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static com.ikonex.ibs_api.security.SecurityUtils.FINANCE_AUTHORIZED_ROLES;
import static com.ikonex.ibs_api.security.SecurityUtils.isRoleAtLeast;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityUtilsRoleHierarchyTest {

    @Test
    void roleOrderIsSysadminToCustomer() {
        // Hierarchy: SYSADMIN > 01 > 02 > 03 > 04 > 05
        assertTrue(isRoleAtLeast("SYSADMIN", "SYSADMIN"));
        assertTrue(isRoleAtLeast("SYSADMIN", "01"));
        assertTrue(isRoleAtLeast("SYSADMIN", "05"));
        assertTrue(isRoleAtLeast("01", "01"));
        assertTrue(isRoleAtLeast("01", "05"));
        assertTrue(isRoleAtLeast("02", "03"));
        assertTrue(isRoleAtLeast("03", "04"));
        assertTrue(isRoleAtLeast("05", "05"));

        assertFalse(isRoleAtLeast("02", "01"));
        assertFalse(isRoleAtLeast("03", "02"));
        assertFalse(isRoleAtLeast("05", "01"));
        assertFalse(isRoleAtLeast(null, "01"));
        assertFalse(isRoleAtLeast("01", null));
    }

    @Test
    void financeAuthorizedRolesContainsManagementNotStaff() {
        List<String> roles = Arrays.asList(FINANCE_AUTHORIZED_ROLES);
        assertTrue(roles.contains("SYSADMIN"));
        assertTrue(roles.contains("ADMIN"));
        assertTrue(roles.contains("01"));
        assertTrue(roles.contains("02"));
        assertFalse(roles.contains("03"));
    }
}