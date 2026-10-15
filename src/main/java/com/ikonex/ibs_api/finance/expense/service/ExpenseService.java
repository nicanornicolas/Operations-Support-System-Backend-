package com.ikonex.ibs_api.finance.expense.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.finance.expense.dto.ExpenseRequest;
import com.ikonex.ibs_api.finance.expense.dto.ExpenseResponse;
import com.ikonex.ibs_api.finance.expense.dto.ExpenseSummary;
import com.ikonex.ibs_api.finance.expense.entity.Expense;
import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import com.ikonex.ibs_api.finance.expense.repository.ExpenseRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.systemsetup.repository.SystemUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ExpenseService {

    private final ExpenseRepository expenseRepository;
    private final SystemUserRepository systemUserRepository;
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;

    @Transactional
    public ExpenseResponse createExpense(ExpenseRequest request) {
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        CustomerUser createdBy = principal != null && principal.getUsername() != null
                ? systemUserRepository.findByUsername(principal.getUsername()).orElse(null)
                : null;
        Expense expense = Expense.builder()
                .amount(scale(request.getAmount()))
                .description(request.getDescription())
                .category(request.getCategory())
                .expenseDate(request.getExpenseDate())
                .receiptUrl(request.getReceiptUrl())
                .vendorName(request.getVendorName())
                .referenceNumber(request.getReferenceNumber())
                .createdBy(createdBy)
                .expenseNumber(generateExpenseNumber())
                .recordedByUsername(principal != null ? principal.getUsername() : null)
                .stationId(principal != null ? principal.getStationId() : null)
                // Tenancy: an expense always belongs to one company. A SYSADMIN must have a company
                // selected in the dashboard; everyone else records in their own company.
                .companyId(companyAssignment.resolveForNewRecord(null))
                .build();
        return toResponse(expenseRepository.save(expense));
    }

    @Transactional(readOnly = true)
    public ExpenseResponse getExpense(UUID id) {
        return toResponse(findExpense(id));
    }

    @Transactional(readOnly = true)
    public Page<ExpenseResponse> getExpenses(Specification<Expense> rlsSpec, LocalDate startDate, LocalDate endDate, ExpenseCategory category, Pageable pageable) {
        validateDateRange(startDate, endDate);

        Specification<Expense> dateSpec = (root, query, cb) -> {
            if (startDate != null && endDate != null) {
                return cb.between(root.get("expenseDate"), startDate, endDate);
            }
            return cb.conjunction();
        };

        Specification<Expense> categorySpec = (root, query, cb) -> {
            if (category != null) {
                return cb.equal(root.get("category"), category);
            }
            return cb.conjunction();
        };

        Specification<Expense> combined = Specification.where(rlsSpec).and(dateSpec).and(categorySpec);
        return expenseRepository.findAll(combined, pageable).map(this::toResponse);
    }

    @Transactional
    public ExpenseResponse updateExpense(UUID id, ExpenseRequest request) {
        Expense expense = findExpense(id);
        expense.setAmount(scale(request.getAmount()));
        expense.setDescription(request.getDescription());
        expense.setCategory(request.getCategory());
        expense.setExpenseDate(request.getExpenseDate());
        expense.setReceiptUrl(request.getReceiptUrl());
        expense.setVendorName(request.getVendorName());
        expense.setReferenceNumber(request.getReferenceNumber());
        return toResponse(expenseRepository.save(expense));
    }

    @Transactional
    public void deleteExpense(UUID id) {
        Expense expense = findExpense(id);
        expenseRepository.delete(expense);
    }

    @Transactional(readOnly = true)
    public ExpenseSummary getExpensesSummary(LocalDate startDate, LocalDate endDate) {
        validateDateRange(startDate, endDate);
        // R-05: summary aggregates must honor RLS (company scope), never union.
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        return ExpenseSummary.builder()
                .startDate(startDate)
                .endDate(endDate)
                .totalExpenses(scale(expenseRepository.sumByDateRangeScoped(scope, startDate, endDate)))
                .expenseCount(expenseRepository.countByDateRangeScoped(scope, startDate, endDate))
                .expensesByCategory(getExpensesByCategory(startDate, endDate))
                .build();
    }

    @Transactional(readOnly = true)
    public Map<ExpenseCategory, BigDecimal> getExpensesByCategory(LocalDate startDate, LocalDate endDate) {
        validateDateRange(startDate, endDate);
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        Map<ExpenseCategory, BigDecimal> result = new EnumMap<>(ExpenseCategory.class);
        for (ExpenseCategory category : ExpenseCategory.values()) {
            result.put(category, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        }
        for (Object[] row : expenseRepository.sumByCategoryBetweenScoped(scope, startDate, endDate)) {
            ExpenseCategory category = parseCategory(row[0]);
            result.put(category, result.get(category).add(scale((BigDecimal) row[1])));
        }
        return result;
    }

    private ExpenseCategory parseCategory(Object rawCategory) {
        if (rawCategory == null) {
            return ExpenseCategory.OTHER;
        }
        try {
            return ExpenseCategory.valueOf(String.valueOf(rawCategory).trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return ExpenseCategory.OTHER;
        }
    }

    /** An expense of another company is "not found", the same answer as one that does not exist (D-11). */
    private Expense findExpense(UUID id) {
        Expense expense = expenseRepository.findById(id)
                .orElseThrow(() -> new ApiException("Expense not found", HttpStatus.NOT_FOUND));
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        if (scope != null && !scope.equalsIgnoreCase(expense.getCompanyId())) {
            throw new ApiException("Expense not found", HttpStatus.NOT_FOUND);
        }
        return expense;
    }

    private void validateDateRange(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            throw new ApiException("startDate and endDate are required", HttpStatus.BAD_REQUEST);
        }
        if (endDate.isBefore(startDate)) {
            throw new ApiException("endDate cannot be before startDate", HttpStatus.BAD_REQUEST);
        }
    }

    private ExpenseResponse toResponse(Expense expense) {
        CustomerUser createdBy = expense.getCreatedBy();
        return ExpenseResponse.builder()
                .id(expense.getId())
                .amount(scale(expense.getAmount()))
                .description(expense.getDescription())
                .category(expense.getCategory())
                .expenseDate(expense.getExpenseDate())
                .receiptUrl(expense.getReceiptUrl())
                .createdById(createdBy != null ? createdBy.getIdxno() : null)
                .createdByUsername(createdBy != null ? createdBy.getUsername() : null)
                .createdAt(expense.getCreatedAt())
                .updatedAt(expense.getUpdatedAt())
                .stationId(expense.getStationId())
                .companyId(expense.getCompanyId())
                .expenseNumber(expense.getExpenseNumber())
                .vendorName(expense.getVendorName())
                .referenceNumber(expense.getReferenceNumber())
                .recordedByUsername(expense.getRecordedByUsername())
                .build();
    }

    private java.time.LocalDateTime nowEat() {
        return com.ikonex.ibs_api.common.util.BusinessTime.nowEat();
    }

    /** Unique inside the company (V2026101371); a number already used there is drawn again. */
    private String generateExpenseNumber() {
        String year = String.valueOf(nowEat().getYear());
        for (int attempt = 0; attempt < 10; attempt++) {
            int rnd = java.util.concurrent.ThreadLocalRandom.current().nextInt(900000) + 100000;
            String candidate = "EXP-" + year + "-" + rnd;
            if (!expenseRepository.existsByExpenseNumber(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate a unique expense number");
    }

    private BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
