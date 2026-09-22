package com.ikonex.ibs_api.equipment.controller;

import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.equipment.dto.AssetItemResponse;
import com.ikonex.ibs_api.equipment.dto.CreateEquipmentRequest;
import com.ikonex.ibs_api.equipment.dto.EquipmentHistoryResponse;
import com.ikonex.ibs_api.equipment.dto.EquipmentListResponse;
import com.ikonex.ibs_api.equipment.dto.PatchEquipmentRequest;
import com.ikonex.ibs_api.equipment.service.EquipmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/equipment")
@RequiredArgsConstructor
@Tag(name = "Equipment", description = "Equipment asset register endpoints")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
public class EquipmentController {

    private final EquipmentService equipmentService;

    @GetMapping
    @Operation(summary = "List equipment assets")
    @ApiResponse(responseCode = "200", description = "Paged equipment assets with KPIs",
            content = @Content(schema = @Schema(implementation = EquipmentListResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<EquipmentListResponse>> listEquipment(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String search,
            Pageable pageable) {
        return ResponseFactory.success("Equipment assets loaded", equipmentService.list(status, type, pageable, search));
    }

    @PostMapping
    @Operation(summary = "Create an equipment asset")
    @ApiResponse(responseCode = "201", description = "Equipment asset created",
            content = @Content(schema = @Schema(implementation = AssetItemResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<AssetItemResponse>> createEquipment(
            @Valid @RequestBody CreateEquipmentRequest request) {
        return ResponseFactory.created("Equipment asset created", equipmentService.create(request));
    }

    @PatchMapping("/{assetId}")
    @Operation(summary = "Patch an equipment asset")
    @ApiResponse(responseCode = "200", description = "Equipment asset updated",
            content = @Content(schema = @Schema(implementation = AssetItemResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<AssetItemResponse>> patchEquipment(
            @PathVariable Long assetId,
            @RequestBody PatchEquipmentRequest request) {
        return ResponseFactory.success("Equipment asset updated", equipmentService.patch(assetId, request));
    }

    @GetMapping("/{assetId}/history")
    @Operation(summary = "List equipment asset history")
    @ApiResponse(responseCode = "200", description = "Equipment asset audit history",
            content = @Content(schema = @Schema(implementation = EquipmentHistoryResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<List<EquipmentHistoryResponse>>> getEquipmentHistory(
            @PathVariable Long assetId) {
        return ResponseFactory.success("Equipment history loaded", equipmentService.history(assetId));
    }
}
