package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenRequest;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenResponse;
import com.ikonex.ibs_api.networkdevice.service.RouterProvisioningService;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/provision")
public class RouterProvisioningController {
    private final RouterProvisioningService service;
    public RouterProvisioningController(RouterProvisioningService service) { this.service = service; }
    @PostMapping("/bootstrap-tokens") @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    public ResponseEntity<ApiResponse<BootstrapTokenResponse>> create(@Valid @RequestBody BootstrapTokenRequest request,
            @AuthenticationPrincipal UserPrincipal principal, HttpServletRequest servletRequest) {
        String company = principal == null ? null : principal.getCompanyScope();
        return ResponseFactory.success("Bootstrap token generated", service.createBootstrapToken(request, company, servletRequest));
    }
    @GetMapping(value = "/bootstrap", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> bootstrap(@RequestParam String token) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=ibs-init.rsc").body(service.deliverProvisioningScript(token));
    }
}
