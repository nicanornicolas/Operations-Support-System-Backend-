package com.ikonex.ibs_api.subscriber.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.subscriber.dto.SubscriberHubResponse;
import com.ikonex.ibs_api.subscriber.service.SubscriberHubService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RequiresPermission(menu = "CUSTOMERS")
@RestController
@RequestMapping("/api/v1/subscribers")
@RequiredArgsConstructor
@Tag(name = "Subscriber Hub", description = "Unified subscriber cockpit endpoints")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class SubscriberHubController {

    private final SubscriberHubService subscriberHubService;

    @GetMapping("/hub")
    @Operation(summary = "List unified subscriber hub rows and KPIs")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
            description = "Subscriber hub retrieved successfully")
    public ResponseEntity<ApiResponse<SubscriberHubResponse>> getSubscriberHub(
            Pageable pageable,
            @RequestParam(required = false) String statusFilter,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String search) {
        return ResponseFactory.success("Subscriber hub retrieved successfully",
                subscriberHubService.getHub(pageable, statusFilter, companyId, search));
    }
}
