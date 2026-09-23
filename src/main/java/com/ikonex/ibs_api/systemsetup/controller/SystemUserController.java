package com.ikonex.ibs_api.systemsetup.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.systemsetup.dto.SystemUserResponse;
import com.ikonex.ibs_api.systemsetup.dto.UpdateSystemUserRequest;
import com.ikonex.ibs_api.systemsetup.dto.AssignRoleRequest;
import com.ikonex.ibs_api.systemsetup.service.SystemUserService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import org.springframework.security.access.prepost.PreAuthorize;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/system/users")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
@Tag(name = "System Users", description = "Manage system users")
public class SystemUserController {

    private final SystemUserService systemUserService;

    // ── GET: All users excluding ─────────────────────────────────
    @Operation(summary = "Get all users excluding role code 05 (customers)",
               security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/staff")
    public ResponseEntity<ApiResponse<List<SystemUserResponse>>> getStaffUsers() {

        List<SystemUserResponse> users = systemUserService.getUsersExcludingRole("05");

        return ResponseEntity.ok(
                ApiResponse.<List<SystemUserResponse>>builder()
                        .status(200)
                        .success(true)
                        .message(users.isEmpty() ? "No users found"
                                : "Users loaded successfully (" + users.size() + " records)")
                        .data(users)
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    @Operation(summary = "Update system user details",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PutMapping("/{idxno}")
    public ResponseEntity<ApiResponse<SystemUserResponse>> updateSystemUser(
            @PathVariable Long idxno,
            @Valid @RequestBody UpdateSystemUserRequest request) {

        SystemUserResponse updated = systemUserService.updateSystemUser(idxno, request);

        return ResponseEntity.ok(
                ApiResponse.<SystemUserResponse>builder()
                        .status(200)
                        .success(true)
                        .message("User details updated successfully")
                        .data(updated)
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    @Operation(summary = "Assign role to system user",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PutMapping("/{idxno}/role")
    public ResponseEntity<ApiResponse<SystemUserResponse>> assignRole(
            @PathVariable Long idxno,
            @Valid @RequestBody AssignRoleRequest request) {

        SystemUserResponse updated = systemUserService.assignRole(idxno, request);

        return ResponseEntity.ok(
                ApiResponse.<SystemUserResponse>builder()
                        .status(200)
                        .success(true)
                        .message("User role updated successfully")
                        .data(updated)
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }
}

/*
package com.ikonex.ibs_api.systemsetup.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.systemsetup.dto.SystemUserResponse;
import com.ikonex.ibs_api.systemsetup.service.SystemUserService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/system/users")
@RequiredArgsConstructor
@Tag(name = "System Users", description = "Manage system users")
public class SystemUserController {

    private final SystemUserService systemUserService;

    // ── GET: All users excluding ─────────────────────────────────
    @Operation(summary = "Get all users excluding role code 05 (customers)",
               security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/staff")
    public ResponseEntity<ApiResponse<List<SystemUserResponse>>> getStaffUsers() {

        List<SystemUserResponse> users = systemUserService.getUsersExcludingRole("05");

        return ResponseEntity.ok(
                ApiResponse.<List<SystemUserResponse>>builder()
                        .status(200)
                        .success(true)
                        .message(users.isEmpty() ? "No users found"
                                : "Users loaded successfully (" + users.size() + " records)")
                        .data(users)
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }
}
*/