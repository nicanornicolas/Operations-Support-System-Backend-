package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/api/v1/hotspot")
@RequiredArgsConstructor
@Tag(name = "Hotspot", description = "Hotspot internet access — packages, payments, sessions")
public class HotspotController {

    private final HotspotSessionService sessionService; 
    private final AuditLogService auditLogService;

    @Operation(summary = "Initiate hotspot payment (public)")
    @PostMapping("/initiate")
    public ResponseEntity<ApiResponse<HotspotSessionResponse>> initiatePayment(@RequestBody HotspotPaymentRequest request) 
    {
        HotspotSession session = sessionService.initiateSession(request);

        auditLogService.log(request.getPhone(),
                AuditModules.PAYMENT_INTEGRATION, "Hotspot Payment Initiated",AuditModules.Action.POST,
                "Hotspot payment initiated — package: " + request.getPackageId(),"/api/v1/hotspot/initiate", true);
        return ResponseFactory.created("STK push sent. Please enter your M-Pesa PIN.",toResponse(session));
    }

    /*now let's handle the sessions: */
    
    
    private HotspotSessionResponse toResponse(HotspotSession s) {
        HotspotSessionResponse r = new HotspotSessionResponse();
        r.setSessionId(s.getId());
        r.setMacAddress(s.getMacAddress());
        r.setClientPhone(s.getClientPhone());
        r.setPayerPhone(s.getPayerPhone());
        r.setPackageName(s.getPackageName());
        r.setAmountPaid(s.getAmountPaid());
        r.setSessionStatus(s.getSessionStatus());
        r.setStartedAt(s.getStartedAt());
        r.setExpiresAt(s.getExpiresAt());
        return r;
    }
    
    /*just move it here for future reference:     
      --we don't need this here: handled by the controller: net packages
    @Operation(summary = "Get active internet packages (public)")
    @GetMapping("/packages")
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> getPackages(@RequestParam(required = false) String category) 
    {
        List<NetPackageResponse> packages = category != null ? netPackageService.getByCategory(category): netPackageService.getAllActive();

        return ResponseFactory.success("Packages loaded", packages);
    }
     */
     
}