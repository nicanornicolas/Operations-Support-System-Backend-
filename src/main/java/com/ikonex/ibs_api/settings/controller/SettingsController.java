package com.ikonex.ibs_api.settings.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.security.stepup.RequireStepUp;
import com.ikonex.ibs_api.settings.dto.SettingsDto;
import com.ikonex.ibs_api.settings.service.SettingsCatalogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Two-pane settings catalog + additive app_settings (Track 6 Phase 3). */
@com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Platform settings; a gateway test names its company in the path")
@RequiresPermission(menu = "SYSTEM")
@RestController
@RequestMapping("/api/v1/settings")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Settings Catalog")
public class SettingsController {

    private final SettingsCatalogService settingsCatalogService;

    @Operation(summary = "Settings catalog with live gateway/provider/setting status")
    @GetMapping("/catalog")
    public ResponseEntity<ApiResponse<SettingsDto.SettingsCatalogResponse>> catalog() {
        return ResponseFactory.success("Settings catalog loaded", settingsCatalogService.catalog());
    }

    @Operation(summary = "Read a single app_setting (secret values masked)")
    @GetMapping("/items/{key}")
    public ResponseEntity<ApiResponse<SettingsDto.AppSettingValue>> item(@PathVariable String key) {
        return ResponseFactory.success("Setting loaded", settingsCatalogService.item(key));
    }

    @Operation(summary = "Update an app_setting (requires step-up)")
    @PutMapping("/items/{key}")
    @RequireStepUp
    public ResponseEntity<ApiResponse<SettingsDto.AppSettingValue>> update(
            @PathVariable String key,
            @RequestBody SettingsDto.SettingsPutRequest body) {
        return ResponseFactory.success("Setting updated", settingsCatalogService.update(key, body.value()));
    }

    @Operation(summary = "Read-only Daraja access-token probe (never performs STK push)")
    @PostMapping("/gateways/{companyCode}/test")
    public ResponseEntity<ApiResponse<SettingsDto.GatewayTestResponse>> testGateway(
            @PathVariable String companyCode) {
        return ResponseFactory.success("Gateway probe complete", settingsCatalogService.testDaraja(companyCode));
    }
}