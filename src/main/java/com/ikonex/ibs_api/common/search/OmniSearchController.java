package com.ikonex.ibs_api.common.search;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// search finds subscribers: whoever may view customers may search (no screen of its own)
@RequiresPermission(menu = "CUSTOMERS")
@RestController
@RequestMapping("/api/v1/search")
@RequiredArgsConstructor
public class OmniSearchController {

    private final OmniSearchService omniSearchService;

    @Operation(summary = "Omni-search across subscribers, routers, CPEs, payments and tickets",
               tags = "Omni Search",
               security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public ResponseEntity<ApiResponse<OmniSearchResponse>> search(
            @RequestParam("q") String q,
            @RequestParam(defaultValue = "20") int limit) {
        OmniSearchResponse response = omniSearchService.search(q, limit);
        return ResponseFactory.success("Search complete", response);
    }
}