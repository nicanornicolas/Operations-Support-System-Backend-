package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.domain.investor.dto.InvestorRevenueSummaryResponse;
import com.ikonex.ibs_api.domain.investor.dto.InvestorRouterListItem;
import com.ikonex.ibs_api.domain.investor.dto.RouterAttributionItem;
import com.ikonex.ibs_api.domain.investor.entity.AgreementStatus;
import com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository;
import com.ikonex.ibs_api.domain.investor.repository.InvestorBillingSnapshotRepository;
import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.network.monitoring.entity.RouterHealthSnapshot;
import com.ikonex.ibs_api.network.monitoring.repository.RouterHealthSnapshotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class InvestorService {

    private final AccountPostingRepository accountPostingRepository;
    private final InvestorAgreementRepository investorAgreementRepository;
    private final InvestorBillingSnapshotRepository investorBillingSnapshotRepository;
    private final RouterHealthSnapshotRepository routerHealthSnapshotRepository;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    private final InvestorChargeEngine chargeEngine;
    private final com.ikonex.ibs_api.domain.investor.repository.RevenueShareRuleRepository ruleRepository;
    private final com.ikonex.ibs_api.platform.tenancy.TenantRegistry tenantRegistry;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyWork companyWork;

    /**
     * RB-5.1 scope-aware revenue summary. A null {@code companyId} means platform scope
     * (all companies, or narrowed by {@code investorId}); a null {@code investorId} means
     * the whole company/platform population. Company roles always pass their own company;
     * an investor passes only its investor id (its routers).
     */
    public InvestorRevenueSummaryResponse getRevenueSummary(String companyId, UUID investorId, YearMonth targetMonth) {
        log.info("Calculating revenue summary company={} investor={} period={}", companyId, investorId, targetMonth);

        java.time.LocalDateTime start = targetMonth.atDay(1).atStartOfDay();
        java.time.LocalDateTime end = targetMonth.atEndOfMonth().atTime(23, 59, 59);
        List<AccountPosting> postings = accountPostingRepository.findRevenuePostingsScoped(companyId, investorId, start, end);

        BigDecimal hotspotGrossRevenue = calculateRevenueByServiceType(postings, "HOTSPOT");
        BigDecimal pppoeGrossRevenue = calculateRevenueByServiceType(postings, "PPPOE");
        BigDecimal totalGrossRevenue = hotspotGrossRevenue.add(pppoeGrossRevenue);

        Integer activePppoeSubscribers = countActivePppoeSubscribers(postings);
        // the fee each month-end statement will charge, worked out now with the same rules:
        // revenue on an investor's routers by that agreement, the rest by the company's own one
        BigDecimal hotspotMaintenanceFee = BigDecimal.ZERO;
        BigDecimal pppoeMaintenanceFee = BigDecimal.ZERO;
        java.util.Map<UUID, List<AccountPosting>> byAgreement = new java.util.HashMap<>();
        java.util.Map<String, UUID> companyAgreements = new java.util.HashMap<>();
        for (AccountPosting posting : postings) {
            UUID agreement = posting.getInvestorAgreementId();
            if (agreement == null) {
                String company = posting.getCompanyId();
                if (!companyAgreements.containsKey(company)) {
                    companyAgreements.put(company, companyAgreementOf(company));
                }
                agreement = companyAgreements.get(company);
            }
            if (agreement != null) {
                byAgreement.computeIfAbsent(agreement, k -> new ArrayList<>()).add(posting);
            }
        }
        for (var entry : byAgreement.entrySet()) {
            hotspotMaintenanceFee = hotspotMaintenanceFee.add(chargeEngine.calculateMaintenanceFee(
                    ruleRepository.findByAgreementIdAndServiceTypeAndIsActiveTrue(entry.getKey(),
                            com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType.HOTSPOT),
                    calculateRevenueByServiceType(entry.getValue(), "HOTSPOT"), 0));
            pppoeMaintenanceFee = pppoeMaintenanceFee.add(chargeEngine.calculateMaintenanceFee(
                    ruleRepository.findByAgreementIdAndServiceTypeAndIsActiveTrue(entry.getKey(),
                            com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType.PPPOE),
                    BigDecimal.ZERO, countActivePppoeSubscribers(entry.getValue())));
        }
        BigDecimal totalMaintenanceDue = hotspotMaintenanceFee.add(pppoeMaintenanceFee);

        BigDecimal netInvestorPayout = totalGrossRevenue.subtract(totalMaintenanceDue);

        List<RouterMonth> routerMonths = investorId == null ? List.of() : routerMonths(companyId, investorId, start, end);
        List<RouterAttributionItem> routerBreakdown = getRouterAttribution(companyId, investorId, start, end, routerMonths);
        BigDecimal routersMonthRevenue = investorId == null ? null : routerMonths.stream()
                .map(RouterMonth::revenue).reduce(BigDecimal.ZERO, BigDecimal::add);

        return new InvestorRevenueSummaryResponse(
                investorId,
                companyId,
                targetMonth,
                totalGrossRevenue,
                hotspotGrossRevenue,
                hotspotMaintenanceFee,
                activePppoeSubscribers,
                pppoeMaintenanceFee,
                totalMaintenanceDue,
                netInvestorPayout,
                routerBreakdown,
                routersMonthRevenue
        );
    }

    public List<com.ikonex.ibs_api.domain.investor.dto.InvestorAgreementView> getAgreements(UUID investorId) {
        log.info("Fetching agreements for investor: {}", investorId);
        return investorAgreementRepository.findByInvestorIdAndStatus(investorId, AgreementStatus.ACTIVE).stream()
                .map(com.ikonex.ibs_api.domain.investor.dto.InvestorAgreementView::from)
                .toList();
    }

    public List<com.ikonex.ibs_api.domain.investor.dto.InvestorBillingSnapshotView> getBillingSnapshots(UUID investorId) {
        log.info("Fetching billing snapshots for investor: {}", investorId);
        return investorBillingSnapshotRepository.findByInvestorIdOrderByPeriodYearMonthDesc(investorId).stream()
                .map(com.ikonex.ibs_api.domain.investor.dto.InvestorBillingSnapshotView::from)
                .toList();
    }

    /**
     * Read-only list of the routers an investor owns today (router_ownership_history, which
     * points at the MikroTik in network_device). No ownership yields an empty list, never an error.
     */
    public List<InvestorRouterListItem> getInvestorRouters(UUID investorId) {
        log.info("Fetching assigned routers for investor: {}", investorId);
        return jdbcTemplate.query("""
                SELECT nd.id, nd.name, nd.ip_address, nd.active, nd.uptime, nd.router_id, s.name AS station_name,
                       nr.model, nr.last_online
                  FROM router_ownership_history o
                  JOIN network_device nd ON nd.id = o.router_id AND nd.tenant_id = o.tenant_id
                  LEFT JOIN stations s ON s.idxno::text = nd.station_id AND s.tenant_id = o.tenant_id
                  LEFT JOIN network_routers nr ON nr.idxno = nd.router_id AND nr.tenant_id = o.tenant_id
                 WHERE o.investor_id = ? AND o.end_date IS NULL
                 ORDER BY nd.name
                """, (rs, n) -> {
            Long routerRow = rs.getObject("router_id", Long.class);
            java.sql.Timestamp lastOnline = rs.getTimestamp("last_online");
            return new InvestorRouterListItem(
                    rs.getLong("id"), rs.getString("name"), rs.getString("model"), rs.getString("ip_address"),
                    rs.getString("station_name"), rs.getObject("active", Boolean.class),
                    lastOnline == null ? null : lastOnline.toLocalDateTime(), rs.getString("uptime"),
                    routerRow == null ? null : routerHealthSnapshotRepository.findLatestByRouterId(routerRow));
        }, investorId);
    }

    /** The company's own standing agreement (kind COMPANY), which is charged on revenue no investor holds. */
    private UUID companyAgreementOf(String companyCode) {
        UUID tenantId = companyCode == null ? null : tenantRegistry.getId(companyCode);
        if (tenantId == null) {
            return null;
        }
        return investorAgreementRepository.findByCompanyIdAndStatus(tenantId, AgreementStatus.ACTIVE).stream()
                .filter(a -> "COMPANY".equals(a.getKind()))
                .map(com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement::getId)
                .findFirst().orElse(null);
    }

    /** The postings are the revenue side of each entry, credits: their negated sum is the revenue. */
    private BigDecimal calculateRevenueByServiceType(List<AccountPosting> postings, String serviceType) {
        return postings.stream()
                .filter(p -> serviceType.equals(p.getServiceType()))
                .map(AccountPosting::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .negate();
    }

    private Integer countActivePppoeSubscribers(List<AccountPosting> postings) {
        long uniqueCustomers = postings.stream()
                .filter(p -> "PPPOE".equals(p.getServiceType()))
                .filter(p -> p.getCustomerId() != null)
                .map(AccountPosting::getCustomerId)
                .distinct()
                .count();
        return (int) uniqueCustomers;
    }

    /**
     * One row per router: what is credited to the investor, and for an investor's routers what
     * the router took in over the whole month. A router the investor held in the month with
     * nothing credited yet is listed too, with zero credited.
     */
    private List<RouterAttributionItem> getRouterAttribution(String companyId, UUID investorId,
                                                             java.time.LocalDateTime start, java.time.LocalDateTime end,
                                                             List<RouterMonth> routerMonths) {
        List<Object[]> results = accountPostingRepository.findRevenueByRouterScoped(companyId, investorId, start, end);
        java.util.Map<Long, RouterMonth> months = new java.util.LinkedHashMap<>();
        routerMonths.forEach(m -> months.put(m.routerId(), m));

        List<RouterAttributionItem> items = new ArrayList<>();
        for (Object[] result : results) {
            Long routerId = result[0] == null ? null : ((Number) result[0]).longValue();
            String routerName = (String) result[1];
            String stationName = (String) result[2];
            BigDecimal hotspotRevenue = (BigDecimal) result[3];
            Integer pppoeSubscribers = ((Number) result[4]).intValue();
            BigDecimal totalAttributedRevenue = (BigDecimal) result[5];
            RouterMonth month = routerId == null ? null : months.remove(routerId);

            items.add(new RouterAttributionItem(
                    UUID.randomUUID(),
                    routerName,
                    stationName,
                    hotspotRevenue,
                    pppoeSubscribers,
                    totalAttributedRevenue,
                    month == null ? null : month.revenue()
            ));
        }
        for (RouterMonth month : months.values()) {
            items.add(new RouterAttributionItem(UUID.randomUUID(), month.routerName(), month.stationName(),
                    BigDecimal.ZERO, 0, BigDecimal.ZERO, month.revenue()));
        }
        return items;
    }

    /** What one router took in over the whole month, whoever it was credited to. */
    record RouterMonth(Long routerId, String routerName, String stationName, BigDecimal revenue) {
    }

    /**
     * Every router the investor held at some point in the month, with all it took in over the
     * whole month (hotspot, PPPoE and TV; the router page's figure). Read in platform scope:
     * under row security an investor reads only the lines already credited to it, and part of
     * the month may have been taken before the router was theirs. Nothing but these totals
     * leaves the read.
     */
    private List<RouterMonth> routerMonths(String companyId, UUID investorId,
                                           java.time.LocalDateTime start, java.time.LocalDateTime end) {
        UUID tenant = companyId == null ? null : tenantRegistry.getId(companyId);
        return companyWork.callUnder(null, "investor:router-month", () -> jdbcTemplate.query("""
                SELECT o.router_id, COALESCE(nd.name, 'Unknown Router') AS router_name, s.name AS station_name,
                       COALESCE(-SUM(ap.amount), 0) AS revenue
                  FROM (SELECT DISTINCT router_id, tenant_id FROM router_ownership_history
                         WHERE investor_id = ? AND start_date <= ? AND (end_date IS NULL OR end_date >= ?)
                           AND (CAST(? AS uuid) IS NULL OR tenant_id = ?)) o
                  JOIN network_device nd ON nd.id = o.router_id
                  LEFT JOIN stations s ON s.idxno::text = nd.station_id AND s.tenant_id = o.tenant_id
                  LEFT JOIN account_postings ap ON ap.router_id = o.router_id AND ap.tenant_id = o.tenant_id
                       AND ap.occurred_at BETWEEN ? AND ? AND ap.amount < 0
                       AND ((ap.account_code LIKE '4%' AND ap.account_code <> '4700')
                            OR ap.account_code IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))
                 GROUP BY o.router_id, nd.name, s.name
                 ORDER BY nd.name
                """, (rs, n) -> new RouterMonth(rs.getLong("router_id"), rs.getString("router_name"),
                        rs.getString("station_name"), rs.getBigDecimal("revenue")),
                investorId, java.sql.Timestamp.valueOf(end), java.sql.Timestamp.valueOf(start), tenant, tenant,
                java.sql.Timestamp.valueOf(start), java.sql.Timestamp.valueOf(end)));
    }
}
