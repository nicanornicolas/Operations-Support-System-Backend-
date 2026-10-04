package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.customer.dto.ImportClientResultDto;
import com.ikonex.ibs_api.customer.service.ClientImportService;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/clients")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class ClientImportController {

    private final ClientImportService clientImportService;

    @Operation(
            summary = "Import clients from CSV",
            description = "Requires a Bearer JWT with role SYSADMIN, ADMIN, 01, or 02.",
            responses = {
                    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "CSV import completed"),
                    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Invalid CSV upload"),
                    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Missing, empty, invalid, or expired Bearer JWT"),
                    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Authenticated user is not allowed to import clients")
            }
    )
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @RequiresPermission(menu = "CUSTOMERS", action = Action.EDIT)
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<ImportClientResultDto>> importClients(
            @RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue = "false") boolean dryRun) {

        return ResponseFactory.success(
                dryRun ? "Client import dry run completed" : "Client import completed",
                clientImportService.importClients(file, dryRun)
        );
    }
}
