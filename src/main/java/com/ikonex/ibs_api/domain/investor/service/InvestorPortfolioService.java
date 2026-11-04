package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio.Account;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio.AgreementLine;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio.DayLine;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio.MonthLine;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio.Party;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio.RouterLine;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio.Rule;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio.Statement;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio.Totals;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository;
import com.ikonex.ibs_api.domain.investor.repository.RevenueShareRuleRepository;
import com.ikonex.ibs_api.domain.investor.scheduler.InvestorBillingScheduler;
import com.ikonex.ibs_api.domain.investor.scheduler.InvestorBillingScheduler.MonthFigures;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.AgreementBalance;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One investor's month (owner request, 2026-10-31): the routers they hold, what each took in
 * and what was credited to them by service, the system fee worked out as the statement does,
 * what they have paid, and the agreements behind it, company by company.
 *
 * <p>Read in platform scope, because part of a router's month may have been taken before it
 * was the investor's and row security shows an investor only what is credited to it. Every
 * query here is therefore narrowed by hand to the investor and, for a company administrator,
 * to their company. The caller decides who may ask for which investor.</p>
 */
@Service
@RequiredArgsConstructor
public class InvestorPortfolioService {

    private static final ZoneId EAT = ZoneId.of("Africa/Nairobi");
    /** Income accounts as the router page counts them (4700 is the platform's fee income). */
    private static final String REVENUE = "((ap.account_code LIKE '4%' AND ap.account_code <> '4700') "
            + "OR ap.account_code IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))";
    private static final int TREND_MONTHS = 6;

    private final JdbcTemplate jdbc;
    private final CompanyWork companyWork;
    private final InvestorAgreementRepository agreementRepository;
    private final RevenueShareRuleRepository ruleRepository;
    private final InvestorBillingScheduler billing;
    private final PlatformFeeService platformFees;

    /**
     * @param tenant   the one company to narrow to (a company administrator's own, or the one a
     *                 SYSADMIN has selected); null for all the investor's companies
     * @param accounts whether to list the investor's login accounts (platform administrators only)
     */
    public InvestorPortfolio portfolio(UUID investorId, UUID tenant, YearMonth period, boolean accounts) {
        return companyWork.callUnder(null, "investor:portfolio", () -> build(investorId, tenant, period, accounts));
    }

    private InvestorPortfolio build(UUID investorId, UUID tenant, YearMonth period, boolean withAccounts) {
        Party party = jdbc.query("""
                SELECT id, code, legal_name, contact_name, phone, email, status
                  FROM investors WHERE id = ? AND kind = 'INVESTOR'
                """, rs -> rs.next() ? new Party(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)) : null, investorId);
        if (party == null) {
            throw new ApiException("Investor not found", HttpStatus.NOT_FOUND);
        }
        LocalDateTime start = period.atDay(1).atStartOfDay();
        LocalDateTime end = period.plusMonths(1).atDay(1).atStartOfDay();
        String tenantSql = tenant == null ? "" : " AND %s.tenant_id = '" + tenant + "'";

        List<InvestorAgreement> agreements = agreementRepository.findByInvestorIdOrderByCreatedAtDesc(investorId).stream()
                .filter(a -> "INVESTOR".equals(a.getKind()))
                .filter(a -> tenant == null || tenant.equals(a.getCompanyId()))
                .toList();

        // ---- routers held at some point in the month (the latest holding of each)
        Map<Long, Holding> holdings = new LinkedHashMap<>();
        jdbc.query("""
                SELECT o.router_id, o.agreement_id, o.start_date, o.end_date, COALESCE(nd.name, 'Router ' || o.router_id),
                       s.name, c.code, c.name, a.agreement_code, nr.last_online
                  FROM router_ownership_history o
                  JOIN companies c ON c.id = o.tenant_id
                  LEFT JOIN investor_agreements a ON a.id = o.agreement_id
                  LEFT JOIN network_device nd ON nd.id = o.router_id
                  LEFT JOIN stations s ON s.idxno::text = nd.station_id AND s.tenant_id = o.tenant_id
                  LEFT JOIN network_routers nr ON nr.idxno = nd.router_id AND nr.tenant_id = o.tenant_id
                 WHERE o.investor_id = ? AND o.start_date < ? AND (o.end_date IS NULL OR o.end_date > ?)%s
                 ORDER BY nd.name, o.start_date
                """.formatted(tenantSql.formatted("o")), rs -> {
            holdings.put(rs.getLong(1), new Holding(rs.getLong(1), rs.getObject(2, UUID.class),
                    ts(rs.getTimestamp(3)), ts(rs.getTimestamp(4)), rs.getString(5), rs.getString(6), rs.getString(7),
                    rs.getString(8), rs.getString(9), ts(rs.getTimestamp(10))));
        }, investorId, Timestamp.valueOf(end), Timestamp.valueOf(start));

        // ---- what each router took in over the whole month, whoever it was credited to
        Map<Long, BigDecimal> tookIn = new HashMap<>();
        if (!holdings.isEmpty()) {
            String in = String.join(",", Collections.nCopies(holdings.size(), "?"));
            List<Object> args = new ArrayList<>(holdings.keySet());
            args.add(Timestamp.valueOf(start));
            args.add(Timestamp.valueOf(end));
            jdbc.query("""
                    SELECT ap.router_id, -SUM(ap.amount) FROM account_postings ap
                     WHERE ap.router_id IN (%s) AND ap.occurred_at >= ? AND ap.occurred_at < ? AND %s
                     GROUP BY ap.router_id
                    """.formatted(in, REVENUE), rs -> {
                tookIn.put(rs.getLong(1), rs.getBigDecimal(2));
            }, args.toArray());
        }

        // ---- what was credited to the investor, per router and service
        Map<Long, Credit> credit = new HashMap<>();
        jdbc.query("""
                SELECT ap.router_id, ap.service_type, -SUM(ap.amount), COUNT(*) FILTER (WHERE ap.amount < 0)
                  FROM account_postings ap
                 WHERE ap.investor_id = ? AND ap.occurred_at >= ? AND ap.occurred_at < ? AND %s%s
                 GROUP BY ap.router_id, ap.service_type
                """.formatted(REVENUE, tenantSql.formatted("ap")), rs -> {
            long router = rs.getLong(1);
            credit.computeIfAbsent(router, k -> new Credit()).add(rs.getString(2), rs.getBigDecimal(3), rs.getInt(4));
        }, investorId, Timestamp.valueOf(start), Timestamp.valueOf(end));

        // ---- each agreement's statement figures for the month, and its standing
        Map<UUID, AgreementBalance> balances = new HashMap<>();
        platformFees.balances(tenant, investorId).forEach(b -> balances.put(b.agreementId(), b));
        Map<UUID, MonthFigures> figures = new HashMap<>();
        Map<UUID, Map<Long, Integer>> payersByRouter = new HashMap<>();
        for (InvestorAgreement agreement : agreements) {
            figures.put(agreement.getId(), billing.monthFigures(agreement, period));
            payersByRouter.put(agreement.getId(), billing.pppoePayersByRouter(agreement, period));
        }

        // ---- one line per router: took in, credited, and its share of its agreement's fee
        List<RouterLine> routers = new ArrayList<>();
        for (Holding h : holdings.values()) {
            Credit c = credit.getOrDefault(h.routerId(), new Credit());
            MonthFigures f = h.agreementId() == null ? null : figures.get(h.agreementId());
            int payers = h.agreementId() == null ? 0
                    : payersByRouter.getOrDefault(h.agreementId(), Map.of()).getOrDefault(h.routerId(), 0);
            BigDecimal fee = BigDecimal.ZERO;
            if (f != null) {
                fee = share(f.hotspotFee(), c.hotspot.add(c.tv), f.hotspotGross())
                        .add(share(f.pppoeFee(), BigDecimal.valueOf(payers), BigDecimal.valueOf(f.pppoePayers())));
            }
            BigDecimal credited = c.total();
            routers.add(new RouterLine(h.routerId(), h.routerName(), h.stationName(), h.companyCode(), h.companyName(),
                    h.agreementId(), h.agreementCode(), h.from(), h.until(), h.lastSeen(),
                    money(tookIn.get(h.routerId())), money(c.hotspot), money(c.tv), money(c.pppoe), money(credited),
                    c.hotspotCount, c.tvCount, payers, money(fee), money(credited.subtract(fee))));
        }

        // ---- the agreements, company by company
        Map<UUID, List<String>> routerNamesByAgreement = new HashMap<>();
        jdbc.query("""
                SELECT o.agreement_id, COALESCE(nd.name, 'Router ' || o.router_id)
                  FROM router_ownership_history o LEFT JOIN network_device nd ON nd.id = o.router_id
                 WHERE o.investor_id = ? AND o.end_date IS NULL
                 ORDER BY nd.name
                """, rs -> {
            routerNamesByAgreement.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(rs.getString(2));
        }, investorId);
        Map<UUID, List<Statement>> statements = new HashMap<>();
        jdbc.query("""
                SELECT agreement_id, snapshot_number, period_year_month, hotspot_gross_revenue, active_pppoe_subscribers,
                       total_maintenance_due, status, id
                  FROM investor_billing_snapshots WHERE investor_id = ?%s
                 ORDER BY period_year_month DESC
                """.formatted(tenant == null ? "" : " AND company_id = '" + tenant + "'"), rs -> {
            statements.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(new Statement(
                    rs.getObject(8, UUID.class), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getInt(5), rs.getBigDecimal(6), rs.getString(7)));
        }, investorId);
        Map<UUID, String[]> companies = new HashMap<>();
        jdbc.query("SELECT id, code, name FROM companies", rs -> {
            companies.put(rs.getObject(1, UUID.class), new String[]{rs.getString(2), rs.getString(3)});
        });
        List<AgreementLine> agreementLines = new ArrayList<>();
        for (InvestorAgreement a : agreements) {
            MonthFigures f = figures.get(a.getId());
            AgreementBalance b = balances.get(a.getId());
            String[] company = companies.getOrDefault(a.getCompanyId(), new String[]{null, null});
            List<Rule> rules = ruleRepository.findByAgreementIdAndIsActiveTrue(a.getId()).stream()
                    .map(r -> new Rule(r.getServiceType().name(), r.getCalculationBasis().name(), r.getRateValue()))
                    .toList();
            agreementLines.add(new AgreementLine(a.getId(), a.getAgreementCode(), a.getName(), company[0], company[1],
                    a.getEffectiveStartDate(), a.getEffectiveEndDate(), a.getStatus().name(), rules,
                    routerNamesByAgreement.getOrDefault(a.getId(), List.of()),
                    money(f.hotspotGross()), f.pppoePayers(), money(f.hotspotFee()), money(f.pppoeFee()),
                    money(f.totalFee()),
                    b == null ? BigDecimal.ZERO : money(b.charged()), b == null ? BigDecimal.ZERO : money(b.paid()),
                    b == null ? BigDecimal.ZERO : money(b.balance()), b == null ? "GOOD" : b.feeStatus(),
                    b == null ? null : b.oldestDueDate(), b == null ? null : b.suspendDate(),
                    statements.getOrDefault(a.getId(), List.of())));
        }

        // ---- the month's totals
        BigDecimal hotspot = BigDecimal.ZERO, tv = BigDecimal.ZERO, pppoe = BigDecimal.ZERO;
        int hotspotCount = 0, tvCount = 0;
        for (Credit c : credit.values()) {
            hotspot = hotspot.add(c.hotspot);
            tv = tv.add(c.tv);
            pppoe = pppoe.add(c.pppoe);
            hotspotCount += c.hotspotCount;
            tvCount += c.tvCount;
        }
        BigDecimal hotspotFee = agreementLines.stream().map(AgreementLine::hotspotFee).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal pppoeFee = agreementLines.stream().map(AgreementLine::pppoeFee).reduce(BigDecimal.ZERO, BigDecimal::add);
        int payers = agreementLines.stream().mapToInt(AgreementLine::pppoePayers).sum();
        BigDecimal credited = hotspot.add(tv).add(pppoe);
        BigDecimal fee = hotspotFee.add(pppoeFee);
        BigDecimal took = tookIn.values().stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<AgreementLine> owed = agreementLines.stream().filter(a -> a.feeOutstanding().signum() > 0).toList();
        Totals totals = new Totals(money(took), money(hotspot), money(tv), money(pppoe), money(credited),
                hotspotCount, tvCount, payers, money(hotspotFee), money(pppoeFee), money(fee),
                money(credited.subtract(fee)),
                sum(agreementLines, AgreementLine::feeCharged), sum(agreementLines, AgreementLine::feePaid),
                sum(agreementLines, AgreementLine::feeOutstanding),
                owed.stream().map(AgreementLine::oldestDueDate).filter(Objects::nonNull).min(LocalDate::compareTo).orElse(null),
                owed.stream().map(AgreementLine::suspendDate).filter(Objects::nonNull).min(LocalDate::compareTo).orElse(null),
                worst(agreementLines.stream().map(AgreementLine::standing).toList()));

        return new InvestorPortfolio(party, period.toString(), period.atDay(1), period.atEndOfMonth(),
                tenant == null ? null : companies.getOrDefault(tenant, new String[]{null})[0], totals, routers,
                daily(investorId, start, end, tenantSql), months(investorId, period, agreements, tenantSql, tenant),
                agreementLines, withAccounts ? accounts(investorId) : List.of());
    }

    /** Credited per day of the month, by service; days with nothing show as zero. */
    private List<DayLine> daily(UUID investorId, LocalDateTime start, LocalDateTime end, String tenantSql) {
        Map<LocalDate, BigDecimal[]> days = new LinkedHashMap<>();
        LocalDate today = LocalDate.now(EAT);
        for (LocalDate d = start.toLocalDate(); d.isBefore(end.toLocalDate()) && !d.isAfter(today); d = d.plusDays(1)) {
            days.put(d, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
        }
        jdbc.query("""
                SELECT ap.occurred_at::date, ap.service_type, -SUM(ap.amount) FROM account_postings ap
                 WHERE ap.investor_id = ? AND ap.occurred_at >= ? AND ap.occurred_at < ? AND %s%s
                 GROUP BY 1, 2
                """.formatted(REVENUE, tenantSql.formatted("ap")), rs -> {
            BigDecimal[] day = days.get(rs.getObject(1, LocalDate.class));
            if (day != null) {
                day[serviceIndex(rs.getString(2))] = day[serviceIndex(rs.getString(2))].add(rs.getBigDecimal(3));
            }
        }, investorId, Timestamp.valueOf(start), Timestamp.valueOf(end));
        List<DayLine> lines = new ArrayList<>();
        days.forEach((d, v) -> lines.add(new DayLine(d, money(v[0]), money(v[1]), money(v[2]))));
        return lines;
    }

    /**
     * The last months up to {@code period}: credited by service, and the fee. A month with
     * statements takes its fee from them; a month without (the running one) is worked out.
     */
    private List<MonthLine> months(UUID investorId, YearMonth period, List<InvestorAgreement> agreements,
                                   String tenantSql, UUID tenant) {
        YearMonth first = period.minusMonths(TREND_MONTHS - 1L);
        Map<String, BigDecimal[]> credited = new LinkedHashMap<>();
        for (YearMonth m = first; !m.isAfter(period); m = m.plusMonths(1)) {
            credited.put(m.toString(), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
        }
        jdbc.query("""
                SELECT to_char(ap.occurred_at, 'YYYY-MM'), ap.service_type, -SUM(ap.amount) FROM account_postings ap
                 WHERE ap.investor_id = ? AND ap.occurred_at >= ? AND ap.occurred_at < ? AND %s%s
                 GROUP BY 1, 2
                """.formatted(REVENUE, tenantSql.formatted("ap")), rs -> {
            BigDecimal[] month = credited.get(rs.getString(1));
            if (month != null) {
                int i = serviceIndex(rs.getString(2));
                month[i] = month[i].add(rs.getBigDecimal(3));
            }
        }, investorId, Timestamp.valueOf(first.atDay(1).atStartOfDay()),
                Timestamp.valueOf(period.plusMonths(1).atDay(1).atStartOfDay()));
        Map<String, BigDecimal> billed = new HashMap<>();
        jdbc.query("""
                SELECT period_year_month, SUM(total_maintenance_due) FROM investor_billing_snapshots
                 WHERE investor_id = ?%s GROUP BY 1
                """.formatted(tenant == null ? "" : " AND company_id = '" + tenant + "'"), rs -> {
            billed.put(rs.getString(1), rs.getBigDecimal(2));
        }, investorId);
        List<MonthLine> lines = new ArrayList<>();
        credited.forEach((m, v) -> {
            BigDecimal fee = billed.get(m);
            boolean fromStatement = fee != null;
            if (!fromStatement) {
                YearMonth month = YearMonth.parse(m);
                fee = agreements.stream()
                        .filter(a -> !a.getEffectiveStartDate().isAfter(month.atEndOfMonth()))
                        .filter(a -> a.getEffectiveEndDate() == null || !a.getEffectiveEndDate().isBefore(month.atDay(1)))
                        .map(a -> billing.monthFigures(a, month).totalFee())
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
            }
            lines.add(new MonthLine(m, money(v[0]), money(v[1]), money(v[2]), money(fee), fromStatement));
        });
        return lines;
    }

    private List<Account> accounts(UUID investorId) {
        return jdbc.query("""
                SELECT username, full_name, COALESCE(isactive, false) FROM users
                 WHERE investor_id = ? AND deleted_at IS NULL ORDER BY username
                """, (rs, n) -> new Account(rs.getString(1), rs.getString(2), rs.getBoolean(3)), investorId);
    }

    // ------------------------------------------------------------------ helpers

    private record Holding(long routerId, UUID agreementId, LocalDateTime from, LocalDateTime until, String routerName,
                           String stationName, String companyCode, String companyName, String agreementCode,
                           LocalDateTime lastSeen) {
    }

    /** Credited to the investor on one router, by service. */
    private static final class Credit {
        BigDecimal hotspot = BigDecimal.ZERO;
        BigDecimal tv = BigDecimal.ZERO;
        BigDecimal pppoe = BigDecimal.ZERO;
        int hotspotCount;
        int tvCount;

        void add(String serviceType, BigDecimal amount, int count) {
            BigDecimal value = amount == null ? BigDecimal.ZERO : amount;
            switch (serviceIndex(serviceType)) {
                case 1 -> { tv = tv.add(value); tvCount += count; }
                case 2 -> pppoe = pppoe.add(value);
                default -> { hotspot = hotspot.add(value); hotspotCount += count; }
            }
        }

        BigDecimal total() {
            return hotspot.add(tv).add(pppoe);
        }
    }

    /** 0 hotspot (and anything else), 1 TV, 2 PPPoE. */
    private static int serviceIndex(String serviceType) {
        if ("TV".equals(serviceType)) return 1;
        if ("PPPOE".equals(serviceType)) return 2;
        return 0;
    }

    /** {@code whole} split in proportion {@code part / of}; nothing when {@code of} is nothing. */
    static BigDecimal share(BigDecimal whole, BigDecimal part, BigDecimal of) {
        if (whole == null || of == null || of.signum() <= 0 || part == null || part.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return whole.multiply(part).divide(of, 2, RoundingMode.HALF_UP);
    }

    /** The worst of the agreements' standings, GOOD when there are none. */
    static String worst(List<String> standings) {
        List<String> order = List.of("GOOD", "DUE", "OVERDUE", "SUSPENDED");
        return standings.stream().filter(order::contains).max((x, y) -> order.indexOf(x) - order.indexOf(y))
                .orElse("GOOD");
    }

    private static BigDecimal sum(List<AgreementLine> lines, java.util.function.Function<AgreementLine, BigDecimal> field) {
        return money(lines.stream().map(field).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private static LocalDateTime ts(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }
}
