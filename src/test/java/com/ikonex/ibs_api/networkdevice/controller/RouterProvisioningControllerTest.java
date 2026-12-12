package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenRequest;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;
import com.ikonex.ibs_api.networkdevice.service.RouterProvisioningService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RouterProvisioningControllerTest {

    private RouterProvisioningService service;
    private RouterProvisioningController controller;

    @BeforeEach
    void setUp() {
        service = mock(RouterProvisioningService.class);
        controller = new RouterProvisioningController(service, mock(NetworkDeviceService.class), mock(TenantRunner.class));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private static void signIn(String role, String companyScope) {
        UserPrincipal user = UserPrincipal.builder().username("tester").role(role).companyScope(companyScope).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    @Test
    void aPlatformAdminRegistersForTheCompanySelectedInTheDashboard() {
        signIn("SYSADMIN", null);
        TenantContext.setCompanyCode("CMP-BST-001");

        controller.create(new BootstrapTokenRequest(), mock(HttpServletRequest.class));

        verify(service).createBootstrapToken(any(), eq("CMP-BST-001"), any());
    }

    @Test
    void aPlatformAdminWithNoCompanySelectedPassesNone() {
        signIn("SYSADMIN", null);

        controller.create(new BootstrapTokenRequest(), mock(HttpServletRequest.class));

        verify(service).createBootstrapToken(any(), isNull(), any());
    }

    @Test
    void aCompanyAdminRegistersForTheirOwnCompany() {
        signIn("01", "CMP-ADR-001");

        controller.create(new BootstrapTokenRequest(), mock(HttpServletRequest.class));

        verify(service).createBootstrapToken(any(), eq("CMP-ADR-001"), any());
    }

    @Test
    void registrationNeedsTheCreatePermissionTheDashboardChecks() throws NoSuchMethodException {
        RequiresPermission permission = RouterProvisioningController.class
                .getMethod("create", BootstrapTokenRequest.class, HttpServletRequest.class)
                .getAnnotation(RequiresPermission.class);

        assertEquals(Action.CREATE, permission.action());
    }
}
