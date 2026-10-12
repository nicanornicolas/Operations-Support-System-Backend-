package com.ikonex.ibs_api.security.permission;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.HandlerMethod;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PermissionRequestInterceptorTest {

    private final PermissionService permissionService = mock(PermissionService.class);
    private final RbacProperties properties = new RbacProperties();
    private final PermissionRequestInterceptor interceptor =
            new PermissionRequestInterceptor(permissionService, properties, new ObjectMapper(),
                    new PermissionShadowRecorder(org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class)));

    static class TestHandlers {
        @RequiresPermission(menu = "SYSTEM_USERS")
        public void gated() {
        }

        @RequiresPermission(menu = "SYSTEM_USERS", denialCode = "NAV_DENIED")
        public void gatedWithCode() {
        }

        @PublicEndpoint("auth login")
        public void publicHandler() {
        }

        public void ungated() {
        }
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void setRole(String role) {
        UserPrincipal principal = UserPrincipal.builder().username("u").role(role).build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private HandlerMethod handler(String method) throws Exception {
        return new HandlerMethod(new TestHandlers(), TestHandlers.class.getMethod(method));
    }

    private static MockHttpServletRequest request(String httpMethod, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest(httpMethod, uri);
        request.setDispatcherType(DispatcherType.REQUEST);
        return request;
    }

    @Test
    void offModeSkipsEntirely() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "OFF");

        assertTrue(interceptor.preHandle(request("GET", "/api/system-users"), new MockHttpServletResponse(),
                handler("gated")));
        verify(permissionService, never()).hasPermission(anyString(), anyString(), any());
    }

    @Test
    void shadowModeLogsAndAllowsEvenWhenDenied() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "SHADOW");
        setRole("04");
        when(permissionService.hasPermission("04", "SYSTEM_USERS", Action.VIEW)).thenReturn(false);

        assertTrue(interceptor.preHandle(request("GET", "/api/system-users"), new MockHttpServletResponse(),
                handler("gated")));
    }

    @Test
    void enforceModeDeniesWithAnnotationCode() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "ENFORCE");
        setRole("04");
        when(permissionService.hasPermission("04", "SYSTEM_USERS", Action.VIEW)).thenReturn(false);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request("GET", "/api/system-users"), response, handler("gatedWithCode")));
        assertEquals(403, response.getStatus());
        assertTrue(response.getContentAsString().contains("NAV_DENIED"));
    }

    @Test
    void enforceModeAllowsWhenPermitted() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "ENFORCE");
        setRole("04");
        when(permissionService.hasPermission("04", "SYSTEM_USERS", Action.VIEW)).thenReturn(true);

        assertTrue(interceptor.preHandle(request("GET", "/api/system-users"), new MockHttpServletResponse(),
                handler("gated")));
    }

    @Test
    void publicEndpointBypassesTheGate() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "ENFORCE");

        assertTrue(interceptor.preHandle(request("POST", "/auth/login"), new MockHttpServletResponse(),
                handler("publicHandler")));
        verify(permissionService, never()).hasPermission(anyString(), anyString(), any());
    }

    @Test
    void unannotatedHandlerIsAllowedThrough() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "ENFORCE");

        assertTrue(interceptor.preHandle(request("GET", "/api/anything"), new MockHttpServletResponse(),
                handler("ungated")));
        verify(permissionService, never()).hasPermission(anyString(), anyString(), any());
    }

    @Test
    void enforceAllowlistFailsClosedForUnannotatedHandlers() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "ENFORCE");
        ReflectionTestUtils.setField(properties, "enforceModules", "security");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request("GET", "/api/anything"), response, handler("ungated")));
        assertEquals(403, response.getStatus());
    }

    @Test
    void enforceAllowlistLeavesOtherModulesUngated() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "ENFORCE");
        ReflectionTestUtils.setField(properties, "enforceModules", "systemsetup");

        assertTrue(interceptor.preHandle(request("GET", "/api/anything"), new MockHttpServletResponse(),
                handler("ungated")));
    }

    @Test
    void shadowAllowlistLogsUngatedModuleAndAllows() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "SHADOW");
        ReflectionTestUtils.setField(properties, "enforceModules", "security");
        setRole("01");

        assertTrue(interceptor.preHandle(request("GET", "/api/anything"), new MockHttpServletResponse(),
                handler("ungated")));
        verify(permissionService, never()).hasPermission(anyString(), anyString(), any());
    }

    @Test
    void nonHandlerAndInfrastructurePathsPassThrough() throws Exception {
        ReflectionTestUtils.setField(properties, "enforcement", "ENFORCE");

        assertTrue(interceptor.preHandle(request("GET", "/actuator/health"), new MockHttpServletResponse(), new Object()));
        assertTrue(interceptor.preHandle(request("GET", "/swagger-ui/index.html"), new MockHttpServletResponse(),
                handler("gated")));
    }
}
