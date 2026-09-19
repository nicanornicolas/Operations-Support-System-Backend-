package com.ikonex.ibs_api.finance.voucher.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.voucher.dto.GenerateVoucherBatchRequest;
import com.ikonex.ibs_api.finance.voucher.dto.VoucherBatchResponse;
import com.ikonex.ibs_api.finance.voucher.entity.VoucherBatch;
import com.ikonex.ibs_api.finance.voucher.service.VoucherBatchService;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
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
@RequestMapping("/api/v1/finance/voucher-batches")
@RequiredArgsConstructor
@Tag(name = "Finance Voucher Batches", description = "Voucher batch ledger minted through the proven hotspot RADIUS path")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
public class FinanceVoucherBatchController {

    private final VoucherBatchService voucherBatchService;
    private final ScopedQueryService scopedQueryService;
    private final AuditLogService auditLogService;

    @PostMapping
    @Operation(summary = "Mint a paid voucher batch (sessions + GL at sale)")
    public ResponseEntity<ApiResponse<VoucherBatchResponse>> generateBatch(
            @RequestHeader(value = "Authorization", required = false) String token,
            @RequestBody GenerateVoucherBatchRequest request) {
        String operator = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername();
        String companyScope = scopedQueryService.resolveEffectiveCompanyScope(null);
        VoucherBatchResponse response = voucherBatchService.generateBatch(request, operator, companyScope);
        auditLogService.log(token, AuditModules.FINANCE, "VOUCHER_BATCH", AuditModules.Action.POST,
                "Minted voucher batch " + response.getBatchNumber() + " (" + response.getQuantity() + " codes)",
                "/api/v1/finance/voucher-batches");
        return ResponseFactory.created("Voucher batch created successfully", response);
    }

    @GetMapping
    @Operation(summary = "Page voucher batches with RLS")
    public ResponseEntity<ApiResponse<Page<VoucherBatchResponse>>> getBatches(
            @RequestParam(required = false) String companyId,
            Pageable pageable) {
        Specification<VoucherBatch> rlsSpec = scopedQueryService.buildScopeSpecification(companyId, null);
        return ResponseFactory.success("Voucher batches retrieved successfully",
                voucherBatchService.pageBatches(rlsSpec, pageable));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a single voucher batch")
    public ResponseEntity<ApiResponse<VoucherBatchResponse>> getBatch(@PathVariable UUID id) {
        return ResponseFactory.success("Voucher batch retrieved successfully", voucherBatchService.getBatch(id));
    }
}