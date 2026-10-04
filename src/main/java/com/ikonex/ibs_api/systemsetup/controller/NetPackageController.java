package com.ikonex.ibs_api.systemsetup.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.systemsetup.dto.NetPackagePatchRequest;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageRequest;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.dto.PackageCatalogDocs;
import com.ikonex.ibs_api.systemsetup.dto.PublicPackageResponse;
import com.ikonex.ibs_api.systemsetup.service.NetPackageService;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.service.HotspotPackageCatalogService;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.security.permission.RequiresPermission;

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
@RequiresPermission(menu = "SYSTEM_PACKAGES")
@Tag(name = "Net Packages", description = "Manage internet packages")
public class NetPackageController {

    private final NetPackageService netPackageService;
    private final HotspotPackageCatalogService hotspotPackageCatalogService;
 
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

    
    @Operation(summary = "Get all active packages", security = @SecurityRequirement(name = "bearerAuth"),
            description = """
                    Authenticated: active packages in the caller's tenant (SYSADMIN: selected tenant or all),
                    full NetPackageResponse. Anonymous (permitted for the captive portal): same behavior as
                    GET /api/v1/hotspot/packages, i.e. one resolved tenant's active + approved packages as the slim
                    public DTO; routerIdentity / clientIp / companyId / serviceType / category are accepted. An unresolvable
                    tenant is 400 HOTSPOT_TENANT_UNRESOLVED (hotspot.public-packages.allow-unscoped=true is an
                    emergency switch that serves every tenant's list again, logged as WARN).

                    """ + PackageCatalogDocs.SOURCE_OF_TRUTH)
    @GetMapping("/active")
    @PublicEndpoint("GET /api/v1/system/packages/active — captive-portal package listing")
    public ResponseEntity<? extends ApiResponse<?>> getAllActive(
            @RequestParam(required = false) String routerIdentity,
            @RequestParam(required = false) String clientIp,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String serviceType) {
        if (SecurityUtils.getCurrentUser() == null) {
            List<PublicPackageResponse> publicList = hotspotPackageCatalogService.catalog(
                    "GET /api/v1/system/packages/active (anonymous)", routerIdentity, clientIp, companyId, category, serviceType);
            return ResponseFactory.success("Active packages loaded successfully", publicList);
        }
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


    @Operation(summary = "Get packages by category", security = @SecurityRequirement(name = "bearerAuth"),
            description = """
                    Tenant-scoped packages of one category. Admin roles (SYSADMIN/ADMIN/01/02) keep the historical
                    default: every row incl. inactive/unapproved (includeInactive=false narrows to sellable). Other
                    callers get only active AND approved rows; includeInactive=true is 403 for them.

                    """ + PackageCatalogDocs.SOURCE_OF_TRUTH)
    @GetMapping("/category/{category}")
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> getByCategory(
            @PathVariable String category,
            @RequestParam(required = false) Boolean includeInactive) {

        return ResponseEntity.ok(
                ApiResponse.<List<NetPackageResponse>>builder()
                        .status(200)
                        .success(true)
                        .message("Packages loaded for category: " + category)
                        .data(netPackageService.getByCategory(category, includeInactive))
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }

   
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