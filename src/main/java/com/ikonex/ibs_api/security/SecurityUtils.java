package com.ikonex.ibs_api.security;

import com.ikonex.ibs_api.security.jwt.UserPrincipal;

import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public class SecurityUtils {

    public static final String ROLE_SYSADMIN = "SYSADMIN";
    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_LEGACY_ADMIN = "01";
    public static final String ROLE_STAFF_ADMIN = "02";
    public static final String ROLE_CUSTOMER = "05";
    public static final String[] SYSTEM_OR_ADMIN_ROLES = {
            ROLE_SYSADMIN,
            ROLE_ADMIN,
            ROLE_LEGACY_ADMIN,
            ROLE_STAFF_ADMIN
    };

    private static final Set<String> SYSTEM_OR_ADMIN_ROLE_SET = Set.of(SYSTEM_OR_ADMIN_ROLES);

    public static UserPrincipal getCurrentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof UserPrincipal) {
            return (UserPrincipal) auth.getPrincipal();
        }
        return null;
    }

    public static String getCurrentUsername() {
        UserPrincipal user = getCurrentUser();
        return user != null ? user.getUsername() : "Anonymous";
    }

    public static boolean isSystemOrAdmin() {
        UserPrincipal user = getCurrentUser();
        if (user == null) {
            return false;
        }
        String role = user.getRole();
        return role != null && SYSTEM_OR_ADMIN_ROLE_SET.contains(role.toUpperCase());
    }
}
