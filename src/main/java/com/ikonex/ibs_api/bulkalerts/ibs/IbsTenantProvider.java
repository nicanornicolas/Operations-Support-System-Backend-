package com.ikonex.ibs_api.bulkalerts.ibs;

import com.ikonex.ibs_api.bulkalerts.core.config.BulkAlertProperties;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertTenantProvider;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * IBS implementation of the tenant bridge: a tenant is an IBS company (by its
 * code, e.g. CMP-BDK-001). Uses the same rules as the rest of IBS:
 * SYSADMIN is the platform admin and may switch company via X-Company-Context;
 * everyone else is pinned to the company in their JWT.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IbsTenantProvider implements AlertTenantProvider {

    private static final Duration PROFILE_TTL = Duration.ofMinutes(5);

    private final JdbcTemplate jdbc;
    private final BulkAlertProperties properties;
    private final Map<String, CachedProfile> profiles = new ConcurrentHashMap<>();

    private record CachedProfile(TenantProfile profile, Instant loadedAt) {
    }

    @Override
    public Optional<String> currentTenantId() {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        if (user == null) {
            return Optional.empty();
        }
        if (SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(user.getRole())) {
            return Optional.ofNullable(blankToNull(TenantContext.getCompanyCode()));
        }
        String scope = blankToNull(user.getCompanyScope());
        return Optional.ofNullable(scope != null ? scope : blankToNull(user.getCompanyId()));
    }

    @Override
    public boolean isPlatformAdmin() {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        return user != null && SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(user.getRole());
    }

    @Override
    public boolean canManageAlerts() {
        return SecurityUtils.getCurrentUser() != null && SecurityUtils.isSystemOrAdmin();
    }

    @Override
    public Optional<String> currentUsername() {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        return user == null ? Optional.empty() : Optional.ofNullable(blankToNull(user.getUsername()));
    }

    @Override
    public boolean tenantExists(String tenantId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM companies WHERE code = ? AND is_active)", Boolean.class, tenantId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public TenantProfile profile(String tenantId) {
        if (tenantId == null) {
            return platformProfile();
        }
        CachedProfile cached = profiles.get(tenantId);
        if (cached != null && cached.loadedAt().plus(PROFILE_TTL).isAfter(Instant.now())) {
            return cached.profile();
        }
        TenantProfile loaded = loadCompany(tenantId);
        profiles.put(tenantId, new CachedProfile(loaded, Instant.now()));
        return loaded;
    }

    private TenantProfile loadCompany(String code) {
        try {
            List<TenantProfile> rows = jdbc.query(
                    "SELECT name, support_phone, support_email FROM companies WHERE code = ?",
                    (rs, i) -> profileOf(code, rs.getString("name"), rs.getString("support_phone"), rs.getString("support_email")),
                    code);
            if (!rows.isEmpty()) {
                return rows.get(0);
            }
            log.warn("[BulkAlerts] Company {} not found; using its code as the display name.", code);
        } catch (Exception e) {
            log.warn("[BulkAlerts] Could not load company {} for placeholders: {}", code, e.getMessage());
        }
        return profileOf(code, code, null, null);
    }

    private TenantProfile platformProfile() {
        BulkAlertProperties.Platform p = properties.getPlatform();
        return profileOf(null, p.getName(), p.getSupportPhone(), p.getSupportEmail());
    }

    /** {{companyName}} is the IBS-friendly alias of {{tenantName}}. */
    private static TenantProfile profileOf(String code, String name, String phone, String email) {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("companyName", name == null ? "" : name);
        vars.put("supportPhone", phone == null ? "" : phone);
        vars.put("supportEmail", email == null ? "" : email);
        return new TenantProfile(code, name, vars);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
