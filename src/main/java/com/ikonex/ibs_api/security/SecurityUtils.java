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
        String caller = canonicalRole(callerRole);
        String target = canonicalRole(targetRole);
        if (caller == null || target == null) return false;
        if (ROLE_SYSADMIN.equals(caller)) return !ROLE_SYSADMIN.equals(target);
        int callerIdx = ROLE_ORDER.indexOf(caller);
        int targetIdx = ROLE_ORDER.indexOf(target);
        if (callerIdx < 0 || targetIdx < 0) {
            return false;
        }
        return callerIdx < targetIdx;
    }

    private static String canonicalRole(String role) {
        String normalized = role.trim().toUpperCase(java.util.Locale.ROOT);
        if (normalized.startsWith("ROLE_")) normalized = normalized.substring(5);
        if (ROLE_ADMIN.equals(normalized)) return ROLE_LEGACY_ADMIN;
        return normalized;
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

    /**
     * Platform-wide data access: SYSADMIN / ADMIN / SUPER_ADMIN (ROLE_ prefix accepted).
     * Company admins (01) and management (02) are NOT platform admins: they see their own
     * company. Use this, not {@link #isSystemOrAdmin()}, to decide what data is visible;
     * isSystemOrAdmin() answers "may perform admin actions".
     */
    public static boolean isPlatformAdmin() {
        return isPlatformAdmin(getCurrentUser());
    }

    public static boolean isPlatformAdmin(UserPrincipal user) {
        if (user == null || user.getRole() == null) {
            return false;
        }
        String role = user.getRole().trim().toUpperCase();
        if (role.startsWith("ROLE_")) {
            role = role.substring("ROLE_".length());
        }
        return role.equals(ROLE_SYSADMIN) || role.equals(ROLE_ADMIN) || role.equals("SUPER_ADMIN");
    }

    public enum ScopeLevel { ALL, COMPANY, STATION, NONE }

    /** What the current caller may see: every company, one company, one station, or nothing. */
    public record DataScope(ScopeLevel level, String companyId, String stationId) {
        public boolean isNone() { return level == ScopeLevel.NONE; }
        public boolean isAll()  { return level == ScopeLevel.ALL; }
    }

    /**
     * The single rule for list/read scoping (tenancy R2):
     * platform admin -> all companies, or the company selected in the dashboard;
     * company admin (01) / management (02) -> their whole company;
     * other staff -> their station when they have one, else their company;
     * no company on the account -> nothing (fail closed).
     */
    public static DataScope currentDataScope() {
        UserPrincipal user = getCurrentUser();
        if (user == null) {
            return new DataScope(ScopeLevel.NONE, null, null);
        }
        if (isPlatformAdmin(user)) {
            String selected = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
            return selected != null && !selected.isBlank()
                    ? new DataScope(ScopeLevel.COMPANY, selected.trim(), null)
                    : new DataScope(ScopeLevel.ALL, null, null);
        }
        String company = user.getCompanyScope() != null && !user.getCompanyScope().isBlank()
                ? user.getCompanyScope() : user.getCompanyId();
        if (company == null || company.isBlank()) {
            return new DataScope(ScopeLevel.NONE, null, null);
        }
        String role = user.getRole() == null ? "" : user.getRole().trim().toUpperCase();
        boolean companyAdmin = ROLE_LEGACY_ADMIN.equals(role) || ROLE_STAFF_ADMIN.equals(role);
        if (!companyAdmin && user.getStationId() != null && !user.getStationId().isBlank()) {
            return new DataScope(ScopeLevel.STATION, company.trim(), user.getStationId());
        }
        return new DataScope(ScopeLevel.COMPANY, company.trim(), null);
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
