package com.ikonex.ibs_api.systemsetup.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.dto.AssignRoleRequest;
import com.ikonex.ibs_api.systemsetup.dto.CreateSystemUserRequest;
import com.ikonex.ibs_api.systemsetup.dto.SystemUserPageResponse;
import com.ikonex.ibs_api.systemsetup.dto.SystemUserPatchRequest;
import com.ikonex.ibs_api.systemsetup.dto.SystemUserResponse;
import com.ikonex.ibs_api.systemsetup.service.SystemUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/** The single canonical staff user API. Tenant scope is enforced by the service. */
@com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Accounts of investors and administrators belong to no company; staff accounts are checked per record by SystemUserService")
@RestController
@RequestMapping("/api/system-users")
@RequiredArgsConstructor
@Tag(name = "System Users", description = "Canonical staff user administration")
@SecurityRequirement(name = "bearerAuth")
public class SystemUsersCrudController {
    private final SystemUserService service;
    private final com.ikonex.ibs_api.platform.tenancy.AccountCompanyLookup accountCompany;
    private final com.ikonex.ibs_api.systemsetup.service.AuditLogService auditLogService;

    @PostMapping
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @RequiresPermission(menu = "SYSTEM_USERS")
    @Operation(summary = "Create a system user")
    public ResponseEntity<ApiResponse<SystemUserResponse>> create(@Valid @RequestBody CreateSystemUserRequest request) {
        // everyone but a SYSADMIN creates in their own company, which the request is already bound to
        var created = com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()
                ? accountCompany.callUnder(companyOfNewAccount(request), "system-users:create", () -> service.createUser(request))
                : service.createUser(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response(201, "System user created", created));
    }

    /**
     * The company a SYSADMIN's new account will be written under: the one named in the
     * request, else none for an investor's login, else the one selected in the switcher.
     */
    private String companyOfNewAccount(CreateSystemUserRequest request) {
        if (request.getCompanyId() != null && !request.getCompanyId().isBlank()) {
            return request.getCompanyId().trim();
        }
        boolean investor = "04".equals(com.ikonex.ibs_api.systemsetup.RoleCodes.normalizeOrOriginal(request.getRole()));
        return investor ? null : com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    @RequiresPermission(menu = "SYSTEM_USERS")
    @Operation(summary = "List staff system users")
    public ResponseEntity<ApiResponse<SystemUserPageResponse>> list(
            @RequestParam(required = false) String q, @RequestParam(required = false) String role,
            @RequestParam(required = false) Boolean active, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100)
            throw new ApiException("page must be >= 0 and size must be between 1 and 100", HttpStatus.BAD_REQUEST);
        // a SYSADMIN with a company selected also sees the logins of that company's investors;
        // those belong to no company, so the list is read in platform scope and narrowed there
        String selected = com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()
                ? com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode() : null;
        var users = selected == null || selected.isBlank()
                ? service.listUsers(q, role, active, page, size)
                : accountCompany.callUnder(null, "system-users:list",
                        () -> service.listUsers(q, role, active, page, size, selected));
        var payload = new SystemUserPageResponse(users.getContent(), users.getTotalElements(), users.getTotalPages(), users.getNumber(), users.getSize());
        return ResponseEntity.ok(response(200, "System users loaded", payload));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    @RequiresPermission(menu = "SYSTEM_USERS")
    @Operation(summary = "Fetch a system user")
    public ResponseEntity<ApiResponse<SystemUserResponse>> get(@PathVariable Long id) {
        return ResponseEntity.ok(response(200, "System user loaded", forAccount(id, "system-users:get", () -> service.getUser(id))));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @RequiresPermission(menu = "SYSTEM_USERS")
    @Operation(summary = "Update a system user")
    public ResponseEntity<ApiResponse<SystemUserResponse>> update(@PathVariable Long id, @Valid @RequestBody SystemUserPatchRequest request) {
        return ResponseEntity.ok(response(200, "System user updated", forAccount(id, "system-users:update", () -> service.patchUser(id, request))));
    }

    @PutMapping("/{id}/role")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @RequiresPermission(menu = "SYSTEM_USERS")
    @Operation(summary = "Change a system user role")
    public ResponseEntity<ApiResponse<SystemUserResponse>> assignRole(@PathVariable Long id, @Valid @RequestBody AssignRoleRequest request) {
        return ResponseEntity.ok(response(200, "User role updated", forAccount(id, "system-users:role", () -> service.assignRole(id, request))));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @RequiresPermission(menu = "SYSTEM_USERS")
    @Operation(summary = "Soft delete a system user")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        forAccount(id, "system-users:delete", () -> {
            service.deleteUser(id);
            return null;
        });
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{id}/investor")
    @PreAuthorize("hasRole('SYSADMIN')")
    @RequiresPermission(menu = "SYSTEM_USERS")
    @Operation(summary = "Link a Network Partner (INVESTOR) user to an investor party")
    public ResponseEntity<ApiResponse<SystemUserResponse>> linkInvestor(
            @PathVariable Long id, @Valid @RequestBody com.ikonex.ibs_api.systemsetup.dto.LinkInvestorRequest request) {
        return ResponseEntity.ok(response(200, "Investor linked", forAccount(id, "system-users:investor", () -> service.linkInvestor(id, request))));
    }

    @PostMapping("/{id}/unlock")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @RequiresPermission(menu = "SYSTEM_USERS", action = com.ikonex.ibs_api.security.permission.Action.EDIT)
    @Operation(summary = "Unlock an account locked after repeated wrong passwords")
    public ResponseEntity<ApiResponse<SystemUserResponse>> unlock(@PathVariable Long id) {
        SystemUserResponse user = forAccount(id, "system-users:unlock", () -> service.unlockUser(id));
        auditLogService.log(com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername(),
                com.ikonex.ibs_api.common.audit.AuditModules.SYSTEM_USERS,
                com.ikonex.ibs_api.common.audit.AuditModules.Sub.ACCOUNT_UNLOCK,
                com.ikonex.ibs_api.common.audit.AuditModules.Action.POST,
                "Account unlocked: " + user.getUsername(), "/api/system-users/" + id + "/unlock", true);
        return ResponseEntity.ok(response(200, "Account unlocked", user));
    }

    @PostMapping("/{id}/reset-password")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @RequiresPermission(menu = "SYSTEM_USERS", action = com.ikonex.ibs_api.security.permission.Action.EDIT)
    @com.ikonex.ibs_api.security.stepup.RequireStepUp
    @Operation(summary = "Set a new password for an account (re-authentication required); also clears a lock")
    public ResponseEntity<ApiResponse<SystemUserResponse>> resetPassword(
            @PathVariable Long id, @Valid @RequestBody com.ikonex.ibs_api.systemsetup.dto.AdminPasswordResetRequest request) {
        SystemUserResponse user = forAccount(id, "system-users:reset-password", () -> service.resetPassword(id, request.getNewPassword()));
        auditLogService.log(com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername(),
                com.ikonex.ibs_api.common.audit.AuditModules.SYSTEM_USERS,
                com.ikonex.ibs_api.common.audit.AuditModules.Sub.PASSWORD_RESET_BY_ADMIN,
                com.ikonex.ibs_api.common.audit.AuditModules.Action.POST,
                "Password reset by an administrator for: " + user.getUsername(), "/api/system-users/" + id + "/reset-password", true);
        return ResponseEntity.ok(response(200, "Password reset", user));
    }

    /**
     * A SYSADMIN works on an account under the account's own company, or in platform scope
     * for one with no company (an investor's login), whatever is selected in the switcher:
     * under the selected company the database would not show such an account at all.
     * Everyone else works within their own company, as the request is bound.
     */
    private <T> T forAccount(Long id, String actor, java.util.function.Supplier<T> work) {
        if (!com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()) {
            return work.get();
        }
        return accountCompany.callUnder(accountCompany.companyCodeByUserId(id), actor, work);
    }

    private static <T> ApiResponse<T> response(int status, String message, T data) {
        return ApiResponse.<T>builder().status(status).success(true).message(message).data(data).timestamp(LocalDateTime.now()).build();
    }
}
