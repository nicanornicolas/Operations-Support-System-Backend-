package com.ikonex.ibs_api.network.monitoring.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.monitoring.dto.RouterOutageDTO;
import com.ikonex.ibs_api.network.monitoring.service.RouterOutageQueryService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read-only: staff at the customer care desk need to see that a site is down while they are
 * looking at Live Sessions, so this is open to role 03 as well as the network roles.
 */
@RestController
@RequestMapping("/api/v1/network/outages")
@RequiredArgsConstructor
@Tag(name = "Router Outages", description = "Periods in which a router did not answer health checks")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class RouterOutageController {

    private final RouterOutageQueryService outageQueryService;
    private final RouterScopeGuard routerScopeGuard;

    @GetMapping
    @Operation(summary = "List router outages",
            description = "Open outages first, then closed ones, newest first. Limited to the caller's company; "
                    + "platform administrators see the company selected in the switcher, or all companies.")
    public ResponseEntity<ApiResponse<List<RouterOutageDTO>>> list(
            @RequestParam(required = false) Long routerId,
            @RequestParam(defaultValue = "false") boolean openOnly,
            @RequestParam(defaultValue = "30") int days) {
        String company = routerScopeGuard.scopeCompany();
        if (routerId != null) {
            routerScopeGuard.require(routerId);
        }
        return ResponseFactory.success("Router outages retrieved",
                outageQueryService.list(company, routerId, openOnly, days));
    }
}
