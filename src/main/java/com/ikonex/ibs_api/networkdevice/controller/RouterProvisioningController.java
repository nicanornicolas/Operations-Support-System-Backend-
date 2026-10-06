package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenRequest;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenResponse;
import com.ikonex.ibs_api.networkdevice.dto.ProvisioningStatusResponse;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.networkdevice.service.RouterProvisioningService;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/v1/provision")
public class RouterProvisioningController {
    private final RouterProvisioningService service;
    private final NetworkDeviceService deviceService;
    private final TenantRunner tenantRunner;
    public RouterProvisioningController(RouterProvisioningService service, NetworkDeviceService deviceService, TenantRunner tenantRunner) {
        this.service = service; this.deviceService = deviceService; this.tenantRunner = tenantRunner;
    }
    @PostMapping("/bootstrap-tokens") @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @RequiresPermission(menu = "NETWORK", action = Action.EDIT)
    public ResponseEntity<ApiResponse<BootstrapTokenResponse>> create(@Valid @RequestBody BootstrapTokenRequest request,
            @AuthenticationPrincipal UserPrincipal principal, HttpServletRequest servletRequest) {
        String company = principal == null ? null : principal.getCompanyScope();
        return ResponseFactory.success("Bootstrap token generated", service.createBootstrapToken(request, company, servletRequest));
    }
    @GetMapping("/devices/{deviceId}/status")
    @RequiresPermission(menu = "NETWORK")
    public ResponseEntity<ApiResponse<ProvisioningStatusResponse>> status(@PathVariable Long deviceId) {
        // findById refuses a router of another company
        return ResponseFactory.success("Provisioning status loaded", service.status(deviceService.findById(deviceId)));
    }
    @GetMapping(value = "/bootstrap", produces = MediaType.TEXT_PLAIN_VALUE)
    @PublicEndpoint("GET /api/v1/provision/bootstrap — RouterOS one-shot bootstrap script fetch (token in query)")
    public ResponseEntity<String> bootstrap(@RequestParam String token) {
        String script = forTokenCompany(token, "ztp:bootstrap", () -> service.deliverProvisioningScript(token), service.rejection());
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=ibs-init.rsc").body(script);
    }
    @GetMapping(value = "/bootstrap/complete", produces = MediaType.TEXT_PLAIN_VALUE)
    @PublicEndpoint("GET /api/v1/provision/bootstrap/complete — last line of the RouterOS bootstrap script (token in query)")
    public ResponseEntity<String> complete(@RequestParam String token) {
        boolean done = forTokenCompany(token, "ztp:complete", () -> service.completeProvisioning(token), false);
        return done ? ResponseEntity.ok("ok") : ResponseEntity.status(HttpStatus.GONE).body("rejected");
    }
    /** The router has no sign-in: the request runs under the company its token was issued for. */
    private <T> T forTokenCompany(String token, String actor, Supplier<T> work, T refused) {
        UUID tenantId = tenantRunner.tenantIdOf(service.companyOf(token));
        return tenantId == null ? refused : tenantRunner.callForTenant(tenantId, actor, work);
    }
}
