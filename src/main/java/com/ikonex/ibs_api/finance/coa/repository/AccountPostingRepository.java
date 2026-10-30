package com.ikonex.ibs_api.finance.coa.repository;

import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    @Query(value = """
            SELECT account_code AS accountCode, balance, posting_count AS postingCount
            FROM v_account_balance
            WHERE CAST(:companyId AS varchar) IS NULL OR company_id = :companyId
            """, nativeQuery = true)
    List<AccountBalanceProjection> findBalancesByCompany(@Param("companyId") String companyId);

    List<AccountPosting> findByAccountCodeAndOccurredAtBetweenOrderByOccurredAtDesc(String accountCode,
                                                                                    LocalDateTime from,
                                                                                    LocalDateTime to,
                                                                                    Pageable pageable);

    List<AccountPosting> findByOccurredAtBetweenOrderByOccurredAtDesc(LocalDateTime from,
                                                                      LocalDateTime to,
                                                                      Pageable pageable);

    @Query(value = """
            SELECT COALESCE(SUM(amount), 0) AS total
            FROM account_postings
            WHERE (CAST(:companyId AS varchar) IS NULL OR company_id = :companyId)
              AND account_code = :accountCode
              AND occurred_at BETWEEN :from AND :to
            """, nativeQuery = true)
    BigDecimal sumForAccountInWindowScoped(@Param("companyId") String companyId,
                                           @Param("accountCode") String accountCode,
                                           @Param("from") LocalDateTime from,
                                           @Param("to") LocalDateTime to);

    @Query("SELECT COALESCE(SUM(ap.amount), 0) FROM AccountPosting ap")
    BigDecimal sumAllAmounts();

    @Query(value = """
            SELECT COALESCE(SUM(amount), 0) AS total
            FROM account_postings
            WHERE (CAST(:companyId AS varchar) IS NULL OR company_id = :companyId)
            """, nativeQuery = true)
    BigDecimal sumAllAmountsByCompany(@Param("companyId") String companyId);

    @Query("SELECT a.accountCode, SUM(a.amount) FROM AccountPosting a " +
           "WHERE a.accountCode LIKE :accountPrefix AND a.occurredAt BETWEEN :start AND :end " +
           "GROUP BY a.accountCode")
    List<Object[]> sumByAccountPrefixAndDateRange(String accountPrefix, LocalDateTime start, LocalDateTime end);

    @Query("SELECT a.accountCode, SUM(a.amount) FROM AccountPosting a " +
           "WHERE a.occurredAt <= :asOfDate " +
           "GROUP BY a.accountCode")
    List<Object[]> sumAllAsOfDate(LocalDateTime asOfDate);

    @Query(value = """
            SELECT account_code AS accountCode, SUM(amount) AS balance
            FROM account_postings
            WHERE (CAST(:companyId AS varchar) IS NULL OR company_id = :companyId)
              AND account_code LIKE :accountPrefix
              AND occurred_at BETWEEN :start AND :end
            GROUP BY account_code
            """, nativeQuery = true)
    List<Object[]> sumByAccountPrefixAndDateRangeScoped(@Param("companyId") String companyId,
                                                        @Param("accountPrefix") String accountPrefix,
                                                        @Param("start") LocalDateTime start,
                                                        @Param("end") LocalDateTime end);

    @Query(value = """
            SELECT account_code AS accountCode, SUM(amount) AS balance
            FROM account_postings
            WHERE (CAST(:companyId AS varchar) IS NULL OR company_id = :companyId)
              AND account_code LIKE :accountPrefix
              AND occurred_at <= :asOfDate
            GROUP BY account_code
            """, nativeQuery = true)
    List<Object[]> sumByAccountPrefixAsOfDateScoped(@Param("companyId") String companyId,
                                                    @Param("accountPrefix") String accountPrefix,
                                                    @Param("asOfDate") LocalDateTime asOfDate);

    @Query(value = """
            SELECT account_code AS accountCode, SUM(amount) AS balance
            FROM account_postings
            WHERE (CAST(:companyId AS varchar) IS NULL OR company_id = :companyId)
              AND occurred_at <= :asOfDate
            GROUP BY account_code
            """, nativeQuery = true)
    List<Object[]> sumAllAsOfDateScoped(@Param("companyId") String companyId,
                                        @Param("asOfDate") LocalDateTime asOfDate);

    List<AccountPosting> findByInvestorIdAndOccurredAtBetween(UUID investorId, LocalDateTime start, LocalDateTime end);

    /**
     * Scope-aware revenue postings for the investor revenue summary (RB-5.1): a null
     * {@code companyId} means platform scope, a null {@code investorId} means the whole
     * company/platform population; supplying both filters to one investor in one company.
     * Only the revenue side of each entry (a credit, so negative, on a 4xxx income account other
     * than 4700, the platform's fee income): the same rule as the router page's revenue.
     */
    @Query("""
            SELECT ap FROM AccountPosting ap
            WHERE (:companyId IS NULL OR ap.companyId = :companyId)
              AND (:investorId IS NULL OR ap.investorId = :investorId)
              AND ap.occurredAt BETWEEN :start AND :end
              AND ap.amount < 0
              AND ((ap.accountCode LIKE '4%' AND ap.accountCode <> '4700')
                   OR ap.accountCode IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))
            """)
    List<AccountPosting> findRevenuePostingsScoped(@Param("companyId") String companyId,
                                                   @Param("investorId") UUID investorId,
                                                   @Param("start") LocalDateTime start,
                                                   @Param("end") LocalDateTime end);

    /**
     * Revenue per router for the investor page: the revenue side of each entry only, as
     * {@link #findRevenuePostingsScoped}. Summing both sides of an entry counted every payment twice.
     */
    @Query(value = """
            SELECT ap.router_id AS routerId,
                   COALESCE(nd.name, 'Unknown Router') AS routerName,
                   COALESCE(s.name, 'Default Station') AS stationName,
                   COALESCE(-SUM(CASE WHEN ap.service_type = 'HOTSPOT' THEN ap.amount ELSE 0 END), 0) AS hotspotRevenue,
                   COUNT(DISTINCT CASE WHEN ap.service_type = 'PPPOE' THEN ap.customer_id END) AS pppoeSubCount,
                   COALESCE(-SUM(ap.amount), 0) AS totalRevenue
            FROM account_postings ap
            LEFT JOIN network_device nd ON ap.router_id = nd.id
            LEFT JOIN stations s ON ap.station_id = s.idxno
            WHERE (CAST(:companyId AS varchar) IS NULL OR ap.company_id = :companyId)
              AND (CAST(:investorId AS uuid) IS NULL OR ap.investor_id = :investorId)
              AND ap.occurred_at BETWEEN :start AND :end
              AND ap.amount < 0
              AND ((ap.account_code LIKE '4%' AND ap.account_code <> '4700')
                   OR ap.account_code IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))
            GROUP BY ap.router_id, nd.name, s.name
            """, nativeQuery = true)
    List<Object[]> findRevenueByRouterScoped(@Param("companyId") String companyId,
                                             @Param("investorId") UUID investorId,
                                             @Param("start") LocalDateTime start,
                                             @Param("end") LocalDateTime end);

    @Query(value = """
            SELECT ap.router_id AS routerId,
                   COALESCE(nd.name, 'Unknown Router') AS routerName,
                   COALESCE(s.name, 'Default Station') AS stationName,
                   COALESCE(SUM(CASE WHEN ap.service_type = 'HOTSPOT' THEN ABS(ap.amount) ELSE 0 END), 0) AS hotspotRevenue,
                   COUNT(DISTINCT CASE WHEN ap.service_type = 'PPPOE' THEN ap.customer_id END) AS pppoeSubCount,
                   COALESCE(SUM(ABS(ap.amount)), 0) AS totalRevenue
            FROM account_postings ap
            LEFT JOIN network_device nd ON ap.router_id = nd.id
            LEFT JOIN stations s ON ap.station_id = s.idxno
            WHERE ap.investor_id = :investorId
              AND ap.occurred_at BETWEEN :start AND :end
            GROUP BY ap.router_id, nd.name, s.name
            """, nativeQuery = true)
    List<Object[]> findRevenueByRouterAndInvestor(@Param("investorId") UUID investorId,
                                                  @Param("start") LocalDateTime start,
                                                  @Param("end") LocalDateTime end);

    @Query(value = """
            SELECT ap.station_id AS stationId,
                   COALESCE(s.name, 'Default Station') AS stationName,
                   COALESCE(SUM(CASE WHEN ap.service_type = 'HOTSPOT' THEN ABS(ap.amount) ELSE 0 END), 0) AS hotspotRevenue,
                   COALESCE(SUM(CASE WHEN ap.service_type = 'PPPOE' THEN ABS(ap.amount) ELSE 0 END), 0) AS pppoeRevenue,
                   COUNT(DISTINCT ap.customer_id) AS customerCount
            FROM account_postings ap
            LEFT JOIN stations s ON ap.station_id = s.idxno
            WHERE (CAST(:companyId AS varchar) IS NULL OR ap.company_id = :companyId)
              AND ap.occurred_at BETWEEN :start AND :end
            GROUP BY ap.station_id, s.name
            """, nativeQuery = true)
    List<Object[]> findRevenueByStation(@Param("companyId") String companyId,
                                        @Param("start") LocalDateTime start,
                                        @Param("end") LocalDateTime end);
}
