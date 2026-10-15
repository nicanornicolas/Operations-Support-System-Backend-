package com.ikonex.ibs_api.networkdiscovery.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdiscovery.dto.FinalizeRouterRequest;
import com.ikonex.ibs_api.networkdiscovery.dto.MikrotikTopologyDto;
import com.ikonex.ibs_api.networkdiscovery.dto.RouterActionRequest;
import com.ikonex.ibs_api.networkdiscovery.dto.RouterActionResponse;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.service.NetworkRouterService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;

import com.ikonex.ibs_api.networkdiscovery.dto.RouterActionRequest;
import com.ikonex.ibs_api.networkdiscovery.dto.RouterActionResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RequiresPermission(menu = "nav-network_routers_onboard")
@RestController
@RequestMapping("/api/v1/network-routers")
@RequiredArgsConstructor
public class NetworkRouterController {

    private final NetworkRouterService networkRouterService;
    private final AuditLogService auditLogService;

    @Operation(summary = "Get pending discovered routers",security = @SecurityRequirement(name = "bearerAuth")
    )
    @GetMapping("/pending")
    public ResponseEntity<ApiResponse<List<NetworkRouter>>> getPendingRouters() {

        List<NetworkRouter> routers = networkRouterService.getPendingRouters();

        auditLogService.log("anonymous",AuditModules.SYSTEM_SETUP,"View Pending Routers","GET","Fetched pending discovered routers",
                            "/api/v1/network-routers/pending",true);

        return ResponseFactory.success("Pending routers loaded",routers);
    }

    @Operation(summary = "Finalize discovered router setup",security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/{id}/finalize")
    public ResponseEntity<ApiResponse<NetworkRouter>> finalizeRouter(@PathVariable Long id,@RequestBody FinalizeRouterRequest request)
     {
        NetworkRouter router = networkRouterService.finalizeRouter(id, request);

        auditLogService.log("anonymous",AuditModules.SYSTEM_SETUP,"Finalize Router Setup","UPDATE","Finalized router ID: " + id,
                "/api/v1/network-routers/" + id + "/finalize",true
        );
        return ResponseFactory.success("Router finalized successfully",router
        );
    }

    @Operation(summary = "Get recursive topology tree",security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/topology")
    public ResponseEntity<ApiResponse<List<MikrotikTopologyDto>>>
    getTopologyTree() {

        List<MikrotikTopologyDto> topology =
                networkRouterService.getTopologyTree();

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "View Router Topology",
                "GET",
                "Fetched recursive topology tree",
                "/api/v1/network-routers/topology",
                true
        );

        return ResponseFactory.success(
                "Topology loaded successfully",
                topology
        );
    }
    @Operation(
            summary = "Get router details",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<NetworkRouter>> getRouterDetails(
            @PathVariable Long id
    ) {

        NetworkRouter router =
                networkRouterService.getRouterDetails(id);

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "View Router Details",
                "GET",
                "Fetched router details for ID: " + id,
                "/api/v1/network-routers/" + id,
                true
        );

        return ResponseFactory.success(
                "Router details loaded",
                router
        );
    }
    
    
    @Operation(summary = "Update router configuration",security = @SecurityRequirement(name = "bearerAuth"))
    @PatchMapping("/{id}")
    public ResponseEntity<ApiResponse<NetworkRouter>>
    updateRouter(
            @PathVariable Long id,
            @RequestBody FinalizeRouterRequest request
    ) {

        NetworkRouter router =
                networkRouterService
                        .updateRouter(id, request);

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "Update Router",
                "PATCH",
                "Updated router ID: " + id,
                "/api/v1/network-routers/" + id,
                true
        );

        return ResponseFactory.success(
                "Router updated successfully",
                router
        );
    }
    
    
    @Operation(
            summary = "Execute router action",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    @PatchMapping("/{id}/action")
    public ResponseEntity<ApiResponse<RouterActionResponse>>
    executeRouterAction(
            @PathVariable Long id,
            @RequestHeader(value = "X-Step-Up-Token", required = false) String stepUpToken,
            @RequestBody RouterActionRequest request
    ) {

        RouterActionResponse response =
                networkRouterService.executeAction(
                        id,
                        request,
                        stepUpToken
                );

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "Router Action",
                "PATCH",
                "Executed "
                        + request.getAction()
                        + " on router ID: "
                        + id,
                "/api/v1/network-routers/"
                        + id
                        + "/action",
                true
        );

        return ResponseFactory.success(
                "Router action executed successfully",
                response
        );
    }
}