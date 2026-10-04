package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.customer.dto.CompensationDtos;
import com.ikonex.ibs_api.customer.service.CustomerCompensationService;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.stepup.RequireStepUp;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Outage compensation — whole-day credits, step-up gated mutation (Track 6 Phase 4). */
@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
@RequiresPermission(menu = "CUSTOMERS")
@Tag(name = "Outage Compensation")
@SecurityRequirement(name = "bearerAuth")
public class CustomerCompensationController {

    private final CustomerCompensationService compensationService;

    @Operation(summary = "Pre-flight affected-subscription count for an outage compensation")
    @GetMapping("/compensation/preview")
    public ResponseEntity<ApiResponse<CompensationDtos.CompensationPreview>> preview(
            @RequestParam(required = false) Long stationId,
            @RequestParam(required = false) Long deviceId,
            @RequestParam Integer extensionHours) {
        return ResponseFactory.success("Compensation preview",
                compensationService.preview(stationId, deviceId, extensionHours));
    }

    @Operation(summary = "Apply bulk compensation (whole-day credits) — requires step-up")
    @RequiresPermission(menu = "CUSTOMERS", action = Action.EDIT)
    @PostMapping("/bulk/compensate")
    @RequireStepUp
    public ResponseEntity<ApiResponse<CompensationDtos.CompensationResult>> compensate(
            @RequestBody CompensationDtos.BulkCompensationRequest request) {
        return ResponseFactory.success("Compensation applied", compensationService.execute(request));
    }
}