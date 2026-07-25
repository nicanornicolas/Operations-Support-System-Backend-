package com.ikonex.ibs_api.security;

import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;

public class SecurityContextEvalTest {

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void evalSecurityUtilsWithNoAuthentication() {
        assertNull(SecurityUtils.getCurrentUser());
        assertEquals("Anonymous", SecurityUtils.getCurrentUsername());
        assertFalse(SecurityUtils.isSystemOrAdmin());
    }

    @Test
    void evalSecurityUtilsWithRegularUserPrincipal() {
        UserPrincipal principal = UserPrincipal.builder()
                .username("john_doe")
                .role("CUSTOMER")
                .stationId("station-abc")
                .companyId("company-xyz")
                .build();

        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(principal, null, null);

        SecurityContextHolder.getContext().setAuthentication(auth);

        assertEquals(principal, SecurityUtils.getCurrentUser());
        assertEquals("john_doe", SecurityUtils.getCurrentUsername());
        assertFalse(SecurityUtils.isSystemOrAdmin());
    }

    @Test
    void evalSecurityUtilsWithAdminPrincipal() {
        UserPrincipal principal = UserPrincipal.builder()
                .username("admin_user")
                .role("ADMIN")
                .stationId("station-abc")
                .companyId("company-xyz")
                .build();

        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(principal, null, null);

        SecurityContextHolder.getContext().setAuthentication(auth);

        assertTrue(SecurityUtils.isSystemOrAdmin());
    }

    @Test
    void evalSecurityUtilsWithSysadminPrincipal() {
        UserPrincipal principal = UserPrincipal.builder()
                .username("sysadmin_user")
                .role("SYSADMIN")
                .stationId("station-abc")
                .companyId("company-xyz")
                .build();

        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(principal, null, null);

        SecurityContextHolder.getContext().setAuthentication(auth);

        assertTrue(SecurityUtils.isSystemOrAdmin());
    }

    @Test
    void evalSecurityUtilsWith01RolePrincipal() {
        UserPrincipal principal = UserPrincipal.builder()
                .username("legacy_admin")
                .role("01")
                .stationId("station-abc")
                .companyId("company-xyz")
                .build();

        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(principal, null, null);

        SecurityContextHolder.getContext().setAuthentication(auth);

        assertTrue(SecurityUtils.isSystemOrAdmin());
    }

    @Test
    void evalSecurityUtilsWith02RolePrincipal() {
        UserPrincipal principal = UserPrincipal.builder()
                .username("staff_admin")
                .role("02")
                .stationId("station-abc")
                .companyId("company-xyz")
                .build();

        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(principal, null, null);

        SecurityContextHolder.getContext().setAuthentication(auth);

        assertTrue(SecurityUtils.isSystemOrAdmin());
    }
}
