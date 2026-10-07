package com.ikonex.ibs_api.finance.statement.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.statement.dto.StatementRequest;
import com.ikonex.ibs_api.finance.statement.dto.StatementResponse;
import com.ikonex.ibs_api.finance.statement.entity.Statement;
import com.ikonex.ibs_api.finance.statement.service.StatementService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/statements")
@RequiredArgsConstructor
@Tag(name = "Statements", description = "Customer statement generation and download APIs")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
@RequiresPermission(menu = "FINANCE")
public class StatementController {

    private final StatementService statementService;
    private final ScopedQueryService scopedQueryService;
    private final AuditLogService auditLogService;

    @PostMapping("/generate")
    @Operation(summary = "Generate a customer statement for a date range or month")
    public ResponseEntity<ApiResponse<StatementResponse>> generateStatement(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @Valid @RequestBody StatementRequest request) {
        StatementResponse response = request.getYearMonth() != null
                ? statementService.generateMonthlyStatement(request.getCustomerId(), request.getYearMonth())
                : statementService.generateStatement(request.getCustomerId(), request.getStartDate(), request.getEndDate());
        auditLogService.log(token, AuditModules.FINANCE, "STATEMENT", AuditModules.Action.POST,
                "Generated statement " + response.getId(), "/api/v1/statements/generate");
        return ResponseFactory.created("Statement generated successfully", response);
    }

    @GetMapping("/{statementId}/download")
    @Operation(summary = "Download a generated statement as PDF")
    public ResponseEntity<ByteArrayResource> downloadStatement(@PathVariable UUID statementId) {
        byte[] pdf = statementService.downloadStatement(statementId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=statement-" + statementId + ".pdf")
                .contentLength(pdf.length)
                .body(new ByteArrayResource(pdf));
    }

    @GetMapping("/customer/{customerId}")
    @Operation(summary = "Get generated statements for a customer")
    public ResponseEntity<ApiResponse<Page<StatementResponse>>> getStatementsByCustomer(
            @PathVariable UUID customerId,
            @RequestParam(required = false) String companyId,
            Pageable pageable) {
        Specification<Statement> rlsSpec = scopedQueryService.buildScopeSpecification(companyId, null);
        return ResponseFactory.success("Statements retrieved successfully",
                statementService.getStatementsByCustomer(customerId, rlsSpec, pageable));
    }
}
