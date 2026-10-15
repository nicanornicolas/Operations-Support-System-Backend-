package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.network.monitoring.controller.RouterOperationsController;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Opening a router (tunnel, WinBox) is for the company admin and SYSADMIN only (owner, 2026-10-13). */
class RemoteAccessRolesTest {

    private static final String ADMINS_ONLY = "hasAnyRole('SYSADMIN','ADMIN','01')";

    @Test
    void tunnelActionsAreForAdminsOnly() {
        assertEquals(ADMINS_ONLY, RemoteAccessController.class.getAnnotation(PreAuthorize.class).value());
    }

    @Test
    void winboxOnOffIsForAdminsOnly() {
        var method = Arrays.stream(RouterOperationsController.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("setWinbox")).findFirst().orElseThrow();
        assertEquals(ADMINS_ONLY, method.getAnnotation(PreAuthorize.class).value());
    }
}
