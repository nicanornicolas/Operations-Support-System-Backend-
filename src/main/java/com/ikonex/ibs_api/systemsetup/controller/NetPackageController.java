package com.ikonex.ibs_api.systemsetup.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.systemsetup.dto.NetPackagePatchRequest;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageRequest;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.service.NetPackageService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/system/packages")
@RequiredArgsConstructor
@Tag(name = "Net Packages", description = "Manage internet packages")
public class NetPackageController {

    private final NetPackageService netPackageService;

    // ── POST: Create ──────────────────────────────────────────────────────────
    @Operation(summary = "Create a new internet package", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping
    public ResponseEntity<ApiResponse<NetPackageResponse>> create(
            @Valid @RequestBody NetPackageRequest request) {

        return ResponseEntity.status(HttpStatus.CREATED).body(
                ApiResponse.<NetPackageResponse>builder()
                        .status(201)
                        .success(true)
                        .message("Package created successfully")
                        .data(netPackageService.create(request))
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    // ── GET: All packages ─────────────────────────────────────────────────────
    @Operation(summary = "Get all packages", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> getAll() {

        return ResponseEntity.ok(
                ApiResponse.<List<NetPackageResponse>>builder()
                        .status(200)
                        .success(true)
                        .message("Packages loaded successfully")
                        .data(netPackageService.getAll())
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    // ── GET: Active packages only ─────────────────────────────────────────────
    @Operation(summary = "Get all active packages", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/active")
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> getAllActive() {

        return ResponseEntity.ok(
                ApiResponse.<List<NetPackageResponse>>builder()
                        .status(200)
                        .success(true)
                        .message("Active packages loaded successfully")
                        .data(netPackageService.getAllActive())
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    // ── GET: By category ──────────────────────────────────────────────────────
    @Operation(summary = "Get packages by category", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/category/{category}")
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> getByCategory(
            @PathVariable String category) {

        return ResponseEntity.ok(
                ApiResponse.<List<NetPackageResponse>>builder()
                        .status(200)
                        .success(true)
                        .message("Packages loaded for category: " + category)
                        .data(netPackageService.getByCategory(category))
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    // ── GET: By ID ────────────────────────────────────────────────────────────
    @Operation(summary = "Get a package by ID", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/{idxno}")
    public ResponseEntity<ApiResponse<NetPackageResponse>> getById(
            @PathVariable Long idxno) {

        return ResponseEntity.ok(
                ApiResponse.<NetPackageResponse>builder()
                        .status(200)
                        .success(true)
                        .message("Package loaded successfully")
                        .data(netPackageService.getById(idxno))
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    // ── PATCH: Partial update ─────────────────────────────────────────────────
    @Operation(summary = "Partially update a package", security = @SecurityRequirement(name = "bearerAuth"))
    @PatchMapping("/{idxno}")
    public ResponseEntity<ApiResponse<NetPackageResponse>> patch(
            @PathVariable Long idxno,
            @RequestBody NetPackagePatchRequest request) {

        return ResponseEntity.ok(
                ApiResponse.<NetPackageResponse>builder()
                        .status(200)
                        .success(true)
                        .message("Package updated successfully")
                        .data(netPackageService.patch(idxno, request))
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    // ── PATCH: Deactivate ─────────────────────────────────────────────────────
    @Operation(summary = "Deactivate a package", security = @SecurityRequirement(name = "bearerAuth"))
    @PatchMapping("/{idxno}/deactivate")
    public ResponseEntity<ApiResponse<NetPackageResponse>> deactivate(
            @PathVariable Long idxno) {

        return ResponseEntity.ok(
                ApiResponse.<NetPackageResponse>builder()
                        .status(200)
                        .success(true)
                        .message("Package deactivated successfully")
                        .data(netPackageService.deactivate(idxno))
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

    // ── DELETE: Hard delete ───────────────────────────────────────────────────
    @Operation(summary = "Permanently delete a package", security = @SecurityRequirement(name = "bearerAuth"))
    @DeleteMapping("/{idxno}")
    public ResponseEntity<ApiResponse<Void>> delete(
            @PathVariable Long idxno) {

        netPackageService.delete(idxno);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .status(200)
                        .success(true)
                        .message("Package deleted successfully")
                        .data(null)
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }
}