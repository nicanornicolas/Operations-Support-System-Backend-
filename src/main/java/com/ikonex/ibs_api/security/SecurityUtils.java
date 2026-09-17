package com.ikonex.ibs_api.security;

import com.ikonex.ibs_api.security.jwt.UserPrincipal;

import java.util.List;
import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public class SecurityUtils {

    public static final String ROLE_SYSADMIN = "SYSADMIN";
    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_LEGACY_ADMIN = "01";
    public static final String ROLE_STAFF_ADMIN = "02";
    public static final String ROLE_MANAGEMENT = "02";
    public static final String ROLE_FINANCE_MANAGER = "03";
    public static final String ROLE_STAFF = "03";
    public static final String ROLE_INVESTOR = "04";
    public static final String ROLE_CUSTOMER = "05";
    public static final String[] SYSTEM_OR_ADMIN_ROLES = {
            ROLE_SYSADMIN,
            ROLE_ADMIN,
            ROLE_LEGACY_ADMIN,
            ROLE_STAFF_ADMIN
    };
    public static final String[] FINANCE_AUTHORIZED_ROLES = {
            ROLE_SYSADMIN,
            ROLE_ADMIN,
            ROLE_LEGACY_ADMIN,
            ROLE_MANAGEMENT
    };

    /**
     * Role hierarchy, most privileged first: SYSADMIN > 01 (Admin) > 02
     * (Management) > 03 (Staff/NOC) > 04 (Investor) > 05 (Customer).
     */
    private static final List<String> ROLE_ORDER = List.of(
            ROLE_SYSADMIN,
            ROLE_LEGACY_ADMIN,
            ROLE_MANAGEMENT,
            ROLE_STAFF,
            ROLE_INVESTOR,
            ROLE_CUSTOMER
    );

    private static final Set<String> SYSTEM_OR_ADMIN_ROLE_SET = Set.of(SYSTEM_OR_ADMIN_ROLES);
    private static final Set<String> FINANCE_AUTHORIZED_ROLE_SET = Set.of(FINANCE_AUTHORIZED_ROLES);

    /**
     * True when the caller's role is equal-or-above the required role in the
     * hierarchy {@code SYSADMIN > 01 > 02 > 03 > 04 > 05}.
     */
    public static boolean isRoleAtLeast(String callerRole, String requiredRole) {
        if (callerRole == null || requiredRole == null) {
            return false;
        }
        String caller = callerRole.toUpperCase();
        String required = requiredRole.toUpperCase();
        if (ROLE_SYSADMIN.equals(caller)) {
            return true;
        }
        int callerIdx = ROLE_ORDER.indexOf(caller);
        int requiredIdx = ROLE_ORDER.indexOf(required);
        if (callerIdx < 0 || requiredIdx < 0) {
            return false;
        }
        return callerIdx <= requiredIdx;
    }

    /**
     * True when the caller's role is strictly above the target role in the
     * hierarchy (a caller may never manage an equal-or-higher role).
     */
    public static boolean canManageRole(String callerRole, String targetRole) {
        if (callerRole == null || targetRole == null) {
            return false;
        }
        String caller = callerRole.toUpperCase();
        String target = targetRole.toUpperCase();
        if (ROLE_SYSADMIN.equals(caller)) {
            return !ROLE_SYSADMIN.equals(target);
        }
        int callerIdx = ROLE_ORDER.indexOf(caller);
        int targetIdx = ROLE_ORDER.indexOf(target);
        if (callerIdx < 0 || targetIdx < 0) {
            return false;
        }
        return callerIdx < targetIdx;
    }

    public static boolean isFinanceAuthorized() {
        UserPrincipal user = getCurrentUser();
        if (user == null) {
            return false;
        }
        String role = user.getRole();
        return role != null && FINANCE_AUTHORIZED_ROLE_SET.contains(role.toUpperCase());
    }

    public static boolean isInvestor() {
        UserPrincipal user = getCurrentUser();
        if (user == null) {
            return false;
        }
        String role = user.getRole();
        return ROLE_INVESTOR.equals(role);
    }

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
