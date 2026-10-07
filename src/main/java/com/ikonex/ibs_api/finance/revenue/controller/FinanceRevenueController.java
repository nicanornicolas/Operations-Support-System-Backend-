package com.ikonex.ibs_api.finance.revenue.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.coa.repository.CoaSpecifications;
import com.ikonex.ibs_api.finance.reports.service.FinanceReportService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/finance")
@RequiredArgsConstructor
@Tag(name = "Finance Revenue & Transactions", description = "Dashboard revenue summary and paginated ledger transaction drill-down")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class FinanceRevenueController {

    private final AccountPostingRepository postingRepository;
    private final FinanceReportService reportService;
    private final ScopedQueryService scopedQueryService;

    @GetMapping("/revenue")
    @RequiresPermission(menu = "REPORTS_REVENUE")
    @Operation(summary = "Get aggregated revenue and P&L breakdown for dashboard widgets")
    public ResponseEntity<ApiResponse<Object>> getRevenueSummary(
            @RequestParam(required = false) String companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {

        LocalDateTime startDateTime = startDate.atStartOfDay();
        LocalDateTime endDateTime = endDate.atTime(23, 59, 59);

        Object summary = reportService.generateProfitLoss(companyId, startDateTime, endDateTime);
        return ResponseFactory.success("Revenue summary retrieved successfully", summary);
    }

    @GetMapping("/transactions")
    @RequiresPermission(menu = "FINANCE_TRANSACTIONS")
    @Operation(summary = "Query paginated ledger postings with multi-dimensional RLS and date filters")
    public ResponseEntity<ApiResponse<Page<AccountPosting>>> getTransactions(
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String investorId,
            @RequestParam(required = false) String accountCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime toDate,
            Pageable pageable) {

        // Enforce 3-tier RLS scoping
        Specification<AccountPosting> rlsSpec = scopedQueryService.buildScopeSpecification(companyId, investorId);

        Specification<AccountPosting> combinedSpec = rlsSpec
                .and(CoaSpecifications.hasAccountCode(accountCode))
                .and(CoaSpecifications.occurredBetween(fromDate, toDate));

        Page<AccountPosting> page = postingRepository.findAll(combinedSpec, pageable);
        return ResponseFactory.success("Transactions retrieved successfully", page);
    }
}
