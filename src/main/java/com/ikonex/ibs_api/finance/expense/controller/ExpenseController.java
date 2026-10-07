package com.ikonex.ibs_api.finance.expense.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.finance.expense.dto.ExpenseRequest;
import com.ikonex.ibs_api.finance.expense.dto.ExpenseResponse;
import com.ikonex.ibs_api.finance.expense.dto.ExpenseSummary;
import com.ikonex.ibs_api.finance.expense.entity.Expense;
import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import com.ikonex.ibs_api.finance.expense.service.ExpenseService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/expenses")
@RequiredArgsConstructor
@Tag(name = "Expenses", description = "Expense management APIs")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
@RequiresPermission(menu = "FINANCE")
public class ExpenseController {

    private final ExpenseService expenseService;
    private final ScopedQueryService scopedQueryService;
    private final AuditLogService auditLogService;

    @PostMapping
    @Operation(summary = "Create an expense")
    public ResponseEntity<ApiResponse<ExpenseResponse>> createExpense(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @Valid @RequestBody ExpenseRequest request) {
        ExpenseResponse response = expenseService.createExpense(request);
        auditLogService.log(token, AuditModules.FINANCE, "EXPENSE", AuditModules.Action.POST,
                "Created expense " + response.getId(), "/api/v1/expenses");
        return ResponseFactory.created("Expense created successfully", response);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get an expense")
    public ResponseEntity<ApiResponse<ExpenseResponse>> getExpense(@PathVariable UUID id) {
        return ResponseFactory.success("Expense retrieved successfully", expenseService.getExpense(id));
    }

    @GetMapping
    @Operation(summary = "Get expenses with date range and category filtering")
    public ResponseEntity<ApiResponse<Page<ExpenseResponse>>> getExpenses(
            @RequestParam(required = false) String companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(required = false) ExpenseCategory category,
            Pageable pageable) {
        Specification<Expense> rlsSpec = scopedQueryService.buildScopeSpecification(companyId, null);
        return ResponseFactory.success("Expenses retrieved successfully",
                expenseService.getExpenses(rlsSpec, startDate, endDate, category, pageable));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update an expense")
    public ResponseEntity<ApiResponse<ExpenseResponse>> updateExpense(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable UUID id,
            @Valid @RequestBody ExpenseRequest request) {
        ExpenseResponse response = expenseService.updateExpense(id, request);
        auditLogService.log(token, AuditModules.FINANCE, "EXPENSE", AuditModules.Action.PUT,
                "Updated expense " + id, "/api/v1/expenses/" + id);
        return ResponseFactory.success("Expense updated successfully", response);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete an expense")
    public ResponseEntity<ApiResponse<Void>> deleteExpense(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable UUID id) {
        expenseService.deleteExpense(id);
        auditLogService.log(token, AuditModules.FINANCE, "EXPENSE", AuditModules.Action.DELETE,
                "Deleted expense " + id, "/api/v1/expenses/" + id);
        return ResponseFactory.success("Expense deleted successfully", null);
    }

    @GetMapping("/summary")
    @Operation(summary = "Get expense summary for a date range")
    public ResponseEntity<ApiResponse<ExpenseSummary>> getExpensesSummary(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return ResponseFactory.success("Expense summary retrieved successfully",
                expenseService.getExpensesSummary(startDate, endDate));
    }

    @GetMapping("/by-category")
    @Operation(summary = "Get expense totals grouped by category")
    public ResponseEntity<ApiResponse<Map<ExpenseCategory, java.math.BigDecimal>>> getExpensesByCategory(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return ResponseFactory.success("Expense category totals retrieved successfully",
                expenseService.getExpensesByCategory(startDate, endDate));
    }
}
