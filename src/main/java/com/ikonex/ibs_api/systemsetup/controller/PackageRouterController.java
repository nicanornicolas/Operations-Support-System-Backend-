package com.ikonex.ibs_api.systemsetup.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.PackageRouterService;
import com.ikonex.ibs_api.systemsetup.service.PackageRouterService.Availability;
import com.ikonex.ibs_api.systemsetup.service.PackageRouterService.PackageAvailability;
import com.ikonex.ibs_api.systemsetup.service.PackageRouterService.RoutersRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Which routers of the company each package is offered on. Works inside one company: a
 * SYSADMIN must have a company selected.
 */
@RestController
@RequestMapping("/api/v1/system/packages")
@RequiredArgsConstructor
@RequiresPermission(menu = "SYSTEM_PACKAGES")
@Tag(name = "Net Packages", description = "Manage internet packages")
public class PackageRouterController {

    private final PackageRouterService packageRouterService;

    @Operation(summary = "Routers and packages of the company, with where each package is offered",
            security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/availability")
    public ResponseEntity<ApiResponse<Availability>> availability() {
        return ResponseFactory.success("Package availability retrieved", packageRouterService.availability());
    }

    @Operation(summary = "Set where a package is offered: ALL routers, or SELECTED with a list of router ids",
            security = @SecurityRequirement(name = "bearerAuth"))
    @PutMapping("/{idxno}/routers")
    public ResponseEntity<ApiResponse<PackageAvailability>> setRouters(@PathVariable Long idxno,
                                                                       @RequestBody RoutersRequest request) {
        return ResponseFactory.success("Package availability updated", packageRouterService.setRouters(idxno, request));
    }

    @Operation(summary = "Switch one package on or off for one router",
            description = "Body: {\"offered\": true|false}. Switching the last router back on returns the package "
                    + "to ALL, so routers added later offer it too.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @PutMapping("/{idxno}/routers/{routerId}")
    public ResponseEntity<ApiResponse<PackageAvailability>> toggle(@PathVariable Long idxno, @PathVariable Long routerId,
                                                                   @RequestBody Map<String, Boolean> body) {
        boolean offered = Boolean.TRUE.equals(body == null ? null : body.get("offered"));
        return ResponseFactory.success(offered ? "Package switched on for the router" : "Package switched off for the router",
                packageRouterService.toggle(idxno, routerId, offered));
    }
}
