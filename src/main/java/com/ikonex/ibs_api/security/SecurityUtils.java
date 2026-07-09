package com.ikonex.ibs_api.security;

import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public class SecurityUtils {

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
        return "SYSADMIN".equalsIgnoreCase(role) || "ADMIN".equalsIgnoreCase(role) || "01".equalsIgnoreCase(role);
    }
}
