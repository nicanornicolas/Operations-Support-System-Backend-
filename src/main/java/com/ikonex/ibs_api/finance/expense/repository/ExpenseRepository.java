package com.ikonex.ibs_api.finance.expense.repository;

import com.ikonex.ibs_api.finance.expense.entity.Expense;
import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Repository
public interface ExpenseRepository extends JpaRepository<Expense, UUID>, JpaSpecificationExecutor<Expense> {

    /** Within the caller's company: row security shows no other company's expenses. */
    boolean existsByExpenseNumber(String expenseNumber);
    Page<Expense> findByExpenseDateBetween(LocalDate startDate, LocalDate endDate, Pageable pageable);
    Page<Expense> findByCategoryAndExpenseDateBetween(ExpenseCategory category, LocalDate startDate, LocalDate endDate, Pageable pageable);
    Page<Expense> findByExpenseDateBetweenAndStationIdAndCompanyId(LocalDate startDate, LocalDate endDate, String stationId, String companyId, Pageable pageable);
    Page<Expense> findByCategoryAndExpenseDateBetweenAndStationIdAndCompanyId(ExpenseCategory category, LocalDate startDate, LocalDate endDate, String stationId, String companyId, Pageable pageable);

    @Query("""
            SELECT COALESCE(SUM(e.amount), 0)
            FROM Expense e
            WHERE e.expenseDate BETWEEN :startDate AND :endDate
            """)
    BigDecimal sumByDateRange(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @Query("""
            SELECT COUNT(e)
            FROM Expense e
            WHERE e.expenseDate BETWEEN :startDate AND :endDate
            """)
    long countByDateRange(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @Query(value = """
            SELECT COALESCE(category, 'OTHER'), COALESCE(SUM(amount), 0)
            FROM expenses
            WHERE expense_date BETWEEN :startDate AND :endDate
            GROUP BY COALESCE(category, 'OTHER')
            """, nativeQuery = true)
    List<Object[]> sumByCategoryBetween(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    /**
     * R-05: company-scoped aggregation variants. {@code companyId == null} means
     * union across companies (SYSADMIN default).
     */
    @Query(value = """
            SELECT COALESCE(SUM(amount), 0) AS total
            FROM expenses
            WHERE (CAST(:companyId AS varchar) IS NULL OR company_id = :companyId)
              AND expense_date BETWEEN :startDate AND :endDate
            """, nativeQuery = true)
    BigDecimal sumByDateRangeScoped(@Param("companyId") String companyId,
                                    @Param("startDate") LocalDate startDate,
                                    @Param("endDate") LocalDate endDate);

    @Query(value = """
            SELECT COUNT(*) AS total
            FROM expenses
            WHERE (CAST(:companyId AS varchar) IS NULL OR company_id = :companyId)
              AND expense_date BETWEEN :startDate AND :endDate
            """, nativeQuery = true)
    long countByDateRangeScoped(@Param("companyId") String companyId,
                                @Param("startDate") LocalDate startDate,
                                @Param("endDate") LocalDate endDate);

    @Query(value = """
            SELECT COALESCE(category, 'OTHER'), COALESCE(SUM(amount), 0)
            FROM expenses
            WHERE (CAST(:companyId AS varchar) IS NULL OR company_id = :companyId)
              AND expense_date BETWEEN :startDate AND :endDate
            GROUP BY COALESCE(category, 'OTHER')
            """, nativeQuery = true)
    List<Object[]> sumByCategoryBetweenScoped(@Param("companyId") String companyId,
                                              @Param("startDate") LocalDate startDate,
                                              @Param("endDate") LocalDate endDate);
}
