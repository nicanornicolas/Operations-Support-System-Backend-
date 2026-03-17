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