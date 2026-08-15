package com.ikonex.ibs_api.finance.coa.repository;

import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface AccountPostingRepository extends JpaRepository<AccountPosting, UUID>, JpaSpecificationExecutor<AccountPosting> {
    boolean existsBySourceTypeAndSourceIdAndAccountCode(String sourceType, UUID sourceId, String accountCode);

    @Query(value = """
            SELECT account_code AS accountCode, balance, posting_count AS postingCount
            FROM v_account_balance
            """, nativeQuery = true)
    List<AccountBalanceProjection> findAllBalances();

    List<AccountPosting> findByAccountCodeAndOccurredAtBetweenOrderByOccurredAtDesc(String accountCode,
                                                                                    LocalDateTime from,
                                                                                    LocalDateTime to,
                                                                                    Pageable pageable);

    List<AccountPosting> findByOccurredAtBetweenOrderByOccurredAtDesc(LocalDateTime from,
                                                                      LocalDateTime to,
                                                                      Pageable pageable);

    @Query("SELECT COALESCE(SUM(ap.amount), 0) FROM AccountPosting ap WHERE ap.accountCode = ?1 AND ap.occurredAt BETWEEN ?2 AND ?3")
    BigDecimal sumForAccountInWindow(String accountCode, LocalDateTime from, LocalDateTime to);

    @Query("SELECT COALESCE(SUM(ap.amount), 0) FROM AccountPosting ap")
    BigDecimal sumAllAmounts();

    @Query("SELECT a.accountCode, SUM(a.amount) FROM AccountPosting a " +
           "WHERE a.accountCode LIKE :accountPrefix AND a.occurredAt BETWEEN :start AND :end " +
           "GROUP BY a.accountCode")
    List<Object[]> sumByAccountPrefixAndDateRange(String accountPrefix, LocalDateTime start, LocalDateTime end);

    @Query("SELECT a.accountCode, SUM(a.amount) FROM AccountPosting a " +
           "WHERE a.accountCode LIKE :accountPrefix AND a.occurredAt <= :asOfDate " +
           "GROUP BY a.accountCode")
    List<Object[]> sumByAccountPrefixAsOfDate(String accountPrefix, LocalDateTime asOfDate);

    @Query("SELECT a.accountCode, SUM(a.amount) FROM AccountPosting a " +
           "WHERE a.occurredAt <= :asOfDate " +
           "GROUP BY a.accountCode")
    List<Object[]> sumAllAsOfDate(LocalDateTime asOfDate);
}
