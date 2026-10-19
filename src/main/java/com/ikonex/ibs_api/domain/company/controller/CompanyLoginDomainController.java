package com.ikonex.ibs_api.domain.company.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.platform.tenancy.PlatformWrite;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * A company's login domain: the part after @ in its staff usernames (admin@spl.com -> spl.com).
 * Once set, new or renamed staff accounts of that company must be name@domain (the database
 * checks it). Customers and investors are not affected. SYSADMIN only.
 * <p>
 * renameStaff = true also turns the company's existing staff usernames into name@domain
 * (jane -> jane@spl.com; jane@old.com -> jane@spl.com). Their passwords do not change.
 * </p>
 */
@RestController
@RequestMapping("/api/v1/companies")
@RequiredArgsConstructor
@PreAuthorize("hasRole('SYSADMIN')")
@Tag(name = "Companies")
@SecurityRequirement(name = "bearerAuth")
public class CompanyLoginDomainController {

    private static final String DOMAIN_PATTERN = "^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$";

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;
    private final TenantRegistry tenantRegistry;

    public record LoginDomainRequest(String loginDomain, Boolean renameStaff) {
    }

    public record LoginDomainResponse(String companyCode, String loginDomain, int staffRenamed) {
    }

    @Operation(summary = "Company login domain")
    @GetMapping("/{code}/login-domain")
    public ResponseEntity<ApiResponse<LoginDomainResponse>> get(@PathVariable String code) {
        List<String> rows = jdbcTemplate.query("SELECT login_domain FROM companies WHERE code = ?",
                (rs, row) -> rs.getString(1), code.trim().toUpperCase(Locale.ROOT));
        if (rows.isEmpty()) {
            throw new ApiException("Company not found: " + code, HttpStatus.NOT_FOUND);
        }
        return ResponseFactory.success("Login domain", new LoginDomainResponse(code.trim().toUpperCase(Locale.ROOT), rows.get(0), 0));
    }

    @Operation(summary = "Set (or clear) the company login domain; optionally rename existing staff to name@domain")
    @PlatformWrite("A company's login domain belongs to the platform's list of companies")
    @PutMapping("/{code}/login-domain")
    public ResponseEntity<ApiResponse<LoginDomainResponse>> set(@PathVariable String code,
                                                               @RequestBody LoginDomainRequest request) {
        String companyCode = code.trim().toUpperCase(Locale.ROOT);
        String domain = normalise(request == null ? null : request.loginDomain());
        if (domain != null && !domain.matches(DOMAIN_PATTERN)) {
            throw new ApiException("Login domain must look like spl.com or spl (letters, digits, dots and dashes)",
                    HttpStatus.BAD_REQUEST);
        }
        int updated;
        try {
            updated = jdbcTemplate.update("UPDATE companies SET login_domain = ? WHERE code = ?", domain, companyCode);
        } catch (DuplicateKeyException e) {
            throw new ApiException("Login domain " + domain + " is already used by another company", HttpStatus.CONFLICT);
        }
        if (updated == 0) {
            throw new ApiException("Company not found: " + companyCode, HttpStatus.NOT_FOUND);
        }

        int renamed = 0;
        if (domain != null && Boolean.TRUE.equals(request.renameStaff())) {
            UUID tenantId = tenantRegistry.getId(companyCode);
            if (tenantId != null) {
                // staff only; usernames that already end with @domain stay as they are
                renamed = tenantRunner.callForTenant(tenantId, "login-domain:rename-staff", () -> jdbcTemplate.update("""
                        UPDATE users SET username = split_part(username, '@', 1) || '@' || ?
                         WHERE tenant_id = ?
                           AND role NOT IN ('04', '05', 'INVESTOR', 'CUSTOMER')
                           AND lower(username) NOT LIKE ?""", domain, tenantId, "%@" + domain));
            }
        }
        return ResponseFactory.success("Login domain saved", new LoginDomainResponse(companyCode, domain, renamed));
    }

    private static String normalise(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String domain = value.trim().toLowerCase(Locale.ROOT);
        return domain.startsWith("@") ? domain.substring(1) : domain;
    }
}