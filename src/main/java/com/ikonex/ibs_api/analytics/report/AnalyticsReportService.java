package com.ikonex.ibs_api.analytics.report;

import com.ikonex.ibs_api.analytics.report.AnalyticsQuery.Bucket;
import com.ikonex.ibs_api.analytics.report.AnalyticsQuery.Service;
import com.ikonex.ibs_api.analytics.report.AnalyticsReport.*;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.Amount;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.CodeAmount;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.Lifecycle;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.Payers;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.RevenueTotals;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.SessionTotals;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.Traffic;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.common.web.RequestIdFilter;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The analytics report, one method per page section. Each panel is read on its own and
 * outside any transaction (in PostgreSQL one failed statement would abort the rest), so
 * a panel that fails comes back UNAVAILABLE and the others still load.
 */
@Slf4j
@org.springframework.stereotype.Service
@RequiredArgsConstructor
public class AnalyticsReportService {

    public static final int ARPU_WINDOW_DAYS = 30;
    public static final int ONLINE_REFRESH_SECONDS = 60;
    public static final int MAX_RANKING = 50;
    static final int PANEL_RANKING = 6;
    static final int PLAN_ROWS = 8;
    static final int TALKER_ROWS = 10;
    /** Fewer sessions than this in the period is too little to read a weekly pattern from. */
    static final int HEATMAP_MIN_SESSIONS = 20;

    private static final Map<String, String> SERVICE_LABELS = Map.of(
            "HOTSPOT", "Hotspot", "PPPOE", "PPPoE", "TV", "TV", "OTHER", "Other");
    private static final Map<String, String> METHOD_LABELS = Map.of(
            "MOBILE_MONEY", "Mobile money", "VOUCHER", "Voucher", "CASH", "Cash", "BANK", "Bank", "OTHER", "Other");
    private static final Map<String, String> OUTCOME_LABELS = Map.of(
            "CANCELLED", "Cancelled by the customer", "TIMED_OUT", "No answer on the phone",
            "FAILED", "Rejected by M-Pesa", "EXPIRED", "Prompt expired");
    private static final List<String[]> RENEWAL_BUCKETS = List.of(
            new String[]{"BEFORE_EXPIRY", "Before it ran out"},
            new String[]{"WITHIN_1_DAY", "Within 1 day"},
            new String[]{"WITHIN_3_DAYS", "2 to 3 days"},
            new String[]{"WITHIN_7_DAYS", "4 to 7 days"},
            new String[]{"WITHIN_30_DAYS", "8 to 30 days"},
            new String[]{"LATER", "After 30 days"},
            new String[]{"NOT_RENEWED", "Not yet"});

    private final AnalyticsReportRepository repository;
    private final LiveSessionRepository liveSessionRepository;

    @Value("${outage.detection.enabled:${OUTAGE_DETECTION_ENABLED:true}}")
    private boolean outageDetectionEnabled;

    /** Collects the panels of one response and what failed among them. */
    private static final class Run {
        private final List<Unavailable> unavailable = new ArrayList<>();

        <T> Panel<T> panel(String metric, Supplier<T> read) {
            try {
                return Panel.of(read.get());
            } catch (DataAccessException ex) {
                log.error("Analytics panel {} unavailable requestId={}", metric, RequestIdFilter.currentRequestId(), ex);
                unavailable.add(new Unavailable(metric, "SOURCE_ERROR"));
                return Panel.unavailable("SOURCE_ERROR", "This figure could not be loaded. Try again shortly.");
            }
        }

        String status() {
            return unavailable.isEmpty() ? "COMPLETE" : "PARTIAL";
        }
    }

    static Context context(AnalyticsQuery q) {
        return new Context(q.companyCode(), q.routerId(), q.routerName(), q.service().name(), q.period().name(),
                q.from(), q.to(), q.previousFrom(), q.previousTo(), q.zone().getId(), q.currency(),
                q.interval().name(), Instant.now());
    }

    // ------------------------------------------------------------------ summary

    public Summary summary(AnalyticsQuery q) {
        Run run = new Run();
        Kpis kpis = new Kpis(
                run.panel("kpis.activeSubscribers", () -> {
                    Lifecycle l = repository.lifecycle(q);
                    long joined = repository.newSubscriberSeries(q).values().stream().mapToLong(Long::longValue).sum();
                    return new ActiveSubscribers(l.pppoeActive() + l.hotspotActive(), joined);
                }),
                run.panel("kpis.revenue", () -> new Money(str(repository.revenueTotals(q).revenue()), q.currency())),
                run.panel("kpis.arpu", () -> {
                    Payers p = repository.payers(q.withDates(q.today().minusDays(ARPU_WINDOW_DAYS - 1L), q.today()));
                    return new Arpu(p.customers() == 0 ? null : str(divide(p.amount(), p.customers())),
                            q.currency(), ARPU_WINDOW_DAYS, p.customers());
                }),
                run.panel("kpis.sessions", () -> {
                    SessionTotals s = repository.sessionTotals(q);
                    return new Sessions(s.sessions(), s.averageSeconds());
                }),
                run.panel("kpis.dataUsage", () -> dataUsage(repository.sessionTotals(q))),
                run.panel("kpis.onlineNow", () -> new OnlineNow(
                        q.routerId() == null
                                ? liveSessionRepository.getLiveSessionKpis(q.companyCode(), null).currentlyConnected()
                                : repository.onlineNow(q),
                        Instant.now(), ONLINE_REFRESH_SECONDS)),
                run.panel("kpis.payments", () -> new Payments(repository.payers(q).payments())),
                run.panel("kpis.overdue", () -> {
                    AnalyticsReportRepository.Overdue o = repository.overdue(q);
                    return new OverdueInvoices(str(o.amount()), q.currency(), o.invoices(), Instant.now());
                }));
        Panel<PaymentsTrend> trend = run.panel("paymentsTrend", () -> paymentsTrend(q));
        return new Summary(context(q), run.status(), run.unavailable, kpis, trend);
    }

    private static DataUsage dataUsage(SessionTotals s) {
        return new DataUsage(s.uploadBytes() + s.downloadBytes(), s.downloadBytes(), s.uploadBytes());
    }

    PaymentsTrend paymentsTrend(AnalyticsQuery q) {
        boolean expensesIncluded = q.service() == Service.ALL;
        Map<LocalDateTime, Amount> current = repository.revenueSeries(q, q.service());
        Map<LocalDateTime, Amount> previous = repository.revenueSeries(q.previous(), q.service());
        Map<LocalDateTime, BigDecimal> expenses = expensesIncluded ? repository.expenseSeries(q) : Map.of();
        return paymentsTrend(q, current, previous, expenses, expensesIncluded);
    }

    /** Buckets are matched by position: the first bucket of the period with the first of the comparison dates. */
    static PaymentsTrend paymentsTrend(AnalyticsQuery q, Map<LocalDateTime, Amount> current,
                                       Map<LocalDateTime, Amount> previous, Map<LocalDateTime, BigDecimal> expenses,
                                       boolean expensesIncluded) {
        List<Bucket> buckets = q.buckets();
        List<Bucket> previousBuckets = q.previousBuckets();
        List<MoneyPoint> points = new ArrayList<>();
        BigDecimal currentTotal = zero();
        BigDecimal expenseTotal = zero();
        long payments = 0;
        for (int i = 0; i < buckets.size(); i++) {
            Bucket b = buckets.get(i);
            Bucket pb = i < previousBuckets.size() ? previousBuckets.get(i) : null;
            Amount amount = current.getOrDefault(b.start(), new Amount(zero(), 0));
            BigDecimal prior = pb == null ? zero() : previous.getOrDefault(pb.start(), new Amount(zero(), 0)).amount();
            BigDecimal expense = expenses.getOrDefault(b.start(), zero());
            currentTotal = currentTotal.add(amount.amount());
            expenseTotal = expenseTotal.add(expense);
            payments += amount.count();
            points.add(new MoneyPoint(offset(q, b), b.label(), str(amount.amount()),
                    pb == null ? null : offset(q, pb), str(prior), expensesIncluded ? str(expense) : null,
                    amount.count()));
        }
        // the whole comparison range, also where it has more buckets than the period
        BigDecimal previousTotal = previous.values().stream().map(Amount::amount).reduce(zero(), BigDecimal::add);
        return new PaymentsTrend(str(currentTotal), str(previousTotal),
                expensesIncluded ? str(expenseTotal) : null,
                expensesIncluded ? str(currentTotal.subtract(expenseTotal)) : null,
                delta(currentTotal, previousTotal), comparison(currentTotal, previousTotal), payments,
                expensesIncluded, q.currency(), q.interval().name(), points);
    }

    // ------------------------------------------------------------------ revenue

    public Revenue revenue(AnalyticsQuery q) {
        Run run = new Run();
        Panel<Ranking<RankedPackage>> packages = run.panel("topPackages", () -> topPackages(q, PANEL_RANKING));
        Panel<Ranking<RankedCustomer>> customers = run.panel("topCustomers", () -> topCustomers(q, PANEL_RANKING));
        Panel<Mix> mix = run.panel("revenueMix", () -> revenueMix(q));
        Panel<Mix> methods = run.panel("paymentMethods", () -> paymentMethods(q));
        Panel<FailedMpesa> failed = run.panel("failedMpesa", () -> failedMpesa(q));
        Panel<Heatmap> times = run.panel("paymentTimes", () -> {
            List<AnalyticsReportRepository.HeatCell> cells = repository.paymentHeatmap(q);
            long total = cells.stream().mapToLong(AnalyticsReportRepository.HeatCell::count).sum();
            return heatmap(cells, total, 1);
        });
        return new Revenue(context(q), run.status(), run.unavailable, packages, customers, mix, methods, failed, times);
    }

    public Ranking<RankedPackage> topPackages(AnalyticsQuery q, int limit) {
        List<AnalyticsReportRepository.PackageRow> rows = repository.topPackages(q, checkLimit(limit));
        List<RankedPackage> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            AnalyticsReportRepository.PackageRow r = rows.get(i);
            out.add(new RankedPackage(i + 1, r.key(), r.name() == null ? "Unassigned package" : r.name(),
                    r.service(), str(r.amount()), q.currency(), r.customers(), r.payments(),
                    share(r.amount(), r.totalAmount())));
        }
        return new Ranking<>(out, limit);
    }

    public Ranking<RankedCustomer> topCustomers(AnalyticsQuery q, int limit) {
        List<AnalyticsReportRepository.CustomerRow> rows = repository.topCustomers(q, checkLimit(limit));
        List<RankedCustomer> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            AnalyticsReportRepository.CustomerRow r = rows.get(i);
            String name = r.name() != null ? r.name()
                    : r.maskedPhone() != null ? "Hotspot · " + r.maskedPhone() : "Hotspot customer";
            out.add(new RankedCustomer(i + 1, r.key(), name, r.service(), r.maskedPhone(), str(r.amount()),
                    q.currency(), r.payments()));
        }
        return new Ranking<>(out, limit);
    }

    private static int checkLimit(int limit) {
        if (limit < 1 || limit > MAX_RANKING) {
            throw AnalyticsQueryResolver.bad("limit", "must be between 1 and " + MAX_RANKING);
        }
        return limit;
    }

    private Mix revenueMix(AnalyticsQuery q) {
        RevenueTotals totals = repository.revenueTotals(q);
        List<MixRow> rows = new ArrayList<>();
        totals.byBucket().forEach((code, amount) -> {
            // TV is listed only when it earned something; the other three are always shown
            if (!"TV".equals(code) || amount.count() > 0) {
                rows.add(mixRow(code, SERVICE_LABELS.get(code), amount, totals.revenue()));
            }
        });
        return new Mix(str(totals.revenue()), q.currency(), rows);
    }

    private Mix paymentMethods(AnalyticsQuery q) {
        Map<String, Amount> byCode = new LinkedHashMap<>();
        for (String code : List.of("MOBILE_MONEY", "VOUCHER", "CASH", "BANK", "OTHER")) {
            byCode.put(code, new Amount(zero(), 0));
        }
        BigDecimal total = zero();
        for (CodeAmount row : repository.paymentMethods(q)) {
            byCode.put(row.code(), new Amount(row.amount(), row.count()));
            total = total.add(row.amount());
        }
        BigDecimal all = total;
        List<MixRow> rows = new ArrayList<>();
        byCode.forEach((code, amount) -> {
            boolean alwaysListed = !code.equals("CASH") && !code.equals("BANK");
            if (alwaysListed || amount.count() > 0) {
                rows.add(mixRow(code, METHOD_LABELS.get(code), amount, all));
            }
        });
        return new Mix(str(total), q.currency(), rows);
    }

    private static MixRow mixRow(String code, String label, Amount amount, BigDecimal total) {
        return new MixRow(code, label, str(amount.amount()), share(amount.amount(), total), amount.count(),
                amount.count() == 0 ? null : str(divide(amount.amount(), amount.count())));
    }

    private FailedMpesa failedMpesa(AnalyticsQuery q) {
        BigDecimal notPaid = zero();
        long failed = 0;
        long prompts = 0;
        List<PromptOutcome> outcomes = new ArrayList<>();
        for (CodeAmount row : repository.mpesaPrompts(q)) {
            prompts += row.count();
            String label = OUTCOME_LABELS.get(row.code());
            if (label != null) {
                notPaid = notPaid.add(row.amount());
                failed += row.count();
                outcomes.add(new PromptOutcome(row.code(), label, row.count(), str(row.amount())));
            }
        }
        outcomes.sort((a, b) -> Long.compare(b.count(), a.count()));
        return new FailedMpesa(str(notPaid), q.currency(), failed, prompts, outcomes);
    }

    private static Heatmap heatmap(List<AnalyticsReportRepository.HeatCell> measured, long samples, long minimum) {
        long[][] grid = new long[8][24];
        for (AnalyticsReportRepository.HeatCell c : measured) {
            if (c.isoWeekday() >= 1 && c.isoWeekday() <= 7 && c.hour() >= 0 && c.hour() <= 23) {
                grid[c.isoWeekday()][c.hour()] = c.count();
            }
        }
        List<HeatCell> cells = new ArrayList<>(168);
        long max = 0;
        long total = 0;
        for (int d = 1; d <= 7; d++) {
            for (int h = 0; h < 24; h++) {
                cells.add(new HeatCell(d, h, grid[d][h]));
                max = Math.max(max, grid[d][h]);
                total += grid[d][h];
            }
        }
        return new Heatmap(cells, max, total, samples, minimum, samples >= minimum);
    }

    // -------------------------------------------------------------- subscribers

    public Subscribers subscribers(AnalyticsQuery q) {
        Run run = new Run();
        Panel<CountTrend> joined = run.panel("newSubscribers", () -> countTrend(q,
                repository.newSubscriberSeries(q), repository.newSubscriberSeries(q.previous()), null));
        // one read serves both breakdowns, so their totals always agree
        Panel<Lifecycle> states = run.panel("lifecycle", () -> repository.lifecycle(q));
        Panel<Breakdown> byType = map(states, l -> breakdown(
                new CountRow("HOTSPOT", "Hotspot", l.hotspotActive() + l.hotspotPaused() + l.hotspotExpired()),
                new CountRow("PPPOE", "PPPoE", l.pppoeActive() + l.pppoePaused() + l.pppoeExpired())));
        Panel<Breakdown> lifecycle = map(states, l -> breakdown(
                new CountRow("ACTIVE", "Active", l.pppoeActive() + l.hotspotActive()),
                new CountRow("PAUSED", "Paused", l.pppoePaused() + l.hotspotPaused()),
                new CountRow("EXPIRED", "Expired", l.pppoeExpired() + l.hotspotExpired())));
        Panel<ExpiringSoon> expiring = run.panel("expiringSoon", () -> {
            AnalyticsReportRepository.Expiring e = repository.expiring(q);
            return new ExpiringSoon(e.within7(), e.within14(), e.within30(), true, Instant.now());
        });
        Panel<RenewalRate> renewal = run.panel("renewalRate", () -> renewalRate(q));
        Panel<RepeatBuyers> repeat = run.panel("repeatBuyers", () -> {
            Payers p = repository.payers(q);
            return new RepeatBuyers(p.customers(), p.repeatCustomers(),
                    p.customers() == 0 ? null : str(percent(p.repeatCustomers(), p.customers())),
                    p.customers() == 0 ? null : str(divide(BigDecimal.valueOf(p.payments()), p.customers())),
                    p.customers() == 0 ? null : str(divide(p.amount(), p.customers())), q.currency());
        });
        return new Subscribers(context(q), run.status(), run.unavailable, joined, byType, lifecycle, expiring,
                renewal, repeat);
    }

    private static <A, B> Panel<B> map(Panel<A> panel, java.util.function.Function<A, B> f) {
        return panel.data() == null ? new Panel<>(panel.status(), panel.reason(), panel.message(), null)
                : Panel.of(f.apply(panel.data()));
    }

    private static Breakdown breakdown(CountRow... rows) {
        long total = 0;
        for (CountRow row : rows) {
            total += row.count();
        }
        return new Breakdown(total, Instant.now(), List.of(rows));
    }

    private RenewalRate renewalRate(AnalyticsQuery q) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (CodeAmount row : repository.renewals(q)) {
            counts.put(row.code(), row.count());
        }
        long expired = 0;
        long renewed = 0;
        List<CountRow> buckets = new ArrayList<>();
        for (String[] bucket : RENEWAL_BUCKETS) {
            long count = counts.getOrDefault(bucket[0], 0L);
            expired += count;
            if (!bucket[0].equals("NOT_RENEWED")) {
                renewed += count;
            }
            buckets.add(new CountRow(bucket[0], bucket[1], count));
        }
        return new RenewalRate(expired, renewed, expired == 0 ? null : str(percent(renewed, expired)), buckets);
    }

    static CountTrend countTrend(AnalyticsQuery q, Map<LocalDateTime, Long> current, Map<LocalDateTime, Long> previous,
                                 Long peak) {
        List<Bucket> buckets = q.buckets();
        List<Bucket> previousBuckets = q.previousBuckets();
        List<CountPoint> points = new ArrayList<>();
        long currentTotal = 0;
        for (int i = 0; i < buckets.size(); i++) {
            Bucket b = buckets.get(i);
            Bucket pb = i < previousBuckets.size() ? previousBuckets.get(i) : null;
            long value = current.getOrDefault(b.start(), 0L);
            currentTotal += value;
            points.add(new CountPoint(offset(q, b), b.label(), value, pb == null ? null : offset(q, pb),
                    pb == null ? 0L : previous.getOrDefault(pb.start(), 0L)));
        }
        long previousTotal = previous.values().stream().mapToLong(Long::longValue).sum();
        return new CountTrend(currentTotal, previousTotal,
                delta(BigDecimal.valueOf(currentTotal), BigDecimal.valueOf(previousTotal)),
                comparison(BigDecimal.valueOf(currentTotal), BigDecimal.valueOf(previousTotal)), peak,
                q.interval().name(), points);
    }

    // ------------------------------------------------------------------ network

    public Network network(AnalyticsQuery q) {
        Run run = new Run();
        Panel<CountTrend> sessions = run.panel("activeSessions", () -> countTrend(q,
                repository.activeSessionSeries(q), repository.activeSessionSeries(q.previous()),
                repository.peakConcurrentSessions(q)));
        Panel<BytesTrend> usage = run.panel("dataUsage",
                () -> bytesTrend(q, repository.usageSeries(q), repository.usageSeries(q.previous())));
        Panel<DataUsage> upDown = run.panel("uploadDownload", () -> dataUsage(repository.sessionTotals(q)));
        Panel<Ranking<PlanUsage>> plans = run.panel("usageByPlan", () -> usageByPlan(q));
        Panel<Ranking<Talker>> talkers = run.panel("topTalkers", () -> {
            List<AnalyticsReportRepository.Talker> rows = repository.topTalkers(q, TALKER_ROWS);
            List<Talker> out = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                AnalyticsReportRepository.Talker t = rows.get(i);
                out.add(new Talker(i + 1, t.key(), t.name(), t.service(), t.routerName(), t.bytes(), t.sessions()));
            }
            return new Ranking<>(out, TALKER_ROWS);
        });
        Panel<Heatmap> heat = run.panel("trafficHeatmap", () -> {
            AnalyticsReportRepository.TrafficHeat h = repository.trafficHeatmap(q);
            return heatmap(h.cells(), h.sessions(), HEATMAP_MIN_SESSIONS);
        });
        Panel<Downtime> downtime = routerDowntime(q, run);
        return new Network(context(q), run.status(), run.unavailable, sessions, usage, upDown, plans, talkers, heat,
                downtime);
    }

    private Panel<Downtime> routerDowntime(AnalyticsQuery q, Run run) {
        if (!outageDetectionEnabled) {
            return Panel.notConfigured("OUTAGE_TRACKING_OFF",
                    "Router outages are recorded while outage detection is on. Turn it on (outage.detection.enabled) "
                            + "to start tracking downtime.");
        }
        return run.panel("routerDowntime", () -> {
            List<RouterDowntime> rows = repository.downtime(q).stream()
                    .map(d -> new RouterDowntime(d.routerIdxno(), d.deviceId(), d.name(), d.seconds(), d.outages(),
                            d.ongoing()))
                    .toList();
            return new Downtime(rows.stream().mapToLong(RouterDowntime::downtimeSeconds).sum(), rows);
        });
    }

    private Ranking<PlanUsage> usageByPlan(AnalyticsQuery q) {
        List<AnalyticsReportRepository.PlanUsage> rows = repository.usageByPlan(q, PLAN_ROWS);
        Map<String, Long> before = rows.isEmpty() ? Map.of() : repository.usageForPlans(q.previous());
        List<PlanUsage> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            AnalyticsReportRepository.PlanUsage r = rows.get(i);
            long previous = before.getOrDefault(r.key(), 0L);
            out.add(new PlanUsage(i + 1, r.key(), r.name() == null ? "Unmatched plan" : r.name(), r.service(),
                    r.bytes(), previous, delta(BigDecimal.valueOf(r.bytes()), BigDecimal.valueOf(previous))));
        }
        return new Ranking<>(out, PLAN_ROWS);
    }

    static BytesTrend bytesTrend(AnalyticsQuery q, Map<LocalDateTime, Traffic> current,
                                 Map<LocalDateTime, Traffic> previous) {
        List<Bucket> buckets = q.buckets();
        List<Bucket> previousBuckets = q.previousBuckets();
        List<BytesPoint> points = new ArrayList<>();
        long currentTotal = 0;
        for (int i = 0; i < buckets.size(); i++) {
            Bucket b = buckets.get(i);
            Bucket pb = i < previousBuckets.size() ? previousBuckets.get(i) : null;
            long value = bytes(current.get(b.start()));
            currentTotal += value;
            points.add(new BytesPoint(offset(q, b), b.label(), value, pb == null ? null : offset(q, pb),
                    pb == null ? 0L : bytes(previous.get(pb.start()))));
        }
        long previousTotal = previous.values().stream().mapToLong(AnalyticsReportService::bytes).sum();
        return new BytesTrend(currentTotal, previousTotal,
                delta(BigDecimal.valueOf(currentTotal), BigDecimal.valueOf(previousTotal)),
                comparison(BigDecimal.valueOf(currentTotal), BigDecimal.valueOf(previousTotal)),
                q.interval().name(), points);
    }

    private static long bytes(Traffic t) {
        return t == null ? 0L : t.uploadBytes() + t.downloadBytes();
    }

    // ------------------------------------------------------------------ routers

    public Routers routers(AnalyticsQuery q) {
        Run run = new Run();
        Panel<RouterTable> table = run.panel("routerPerformance", () -> routerTable(q));
        return new Routers(context(q), run.status(), run.unavailable, table);
    }

    public List<RouterOption> routerOptions(AnalyticsQuery q) {
        return repository.routerOptions(q.companyCode()).stream()
                .map(r -> new RouterOption(r.deviceId(), r.name(),
                        r.online() == null ? "UNKNOWN" : r.online() ? "ONLINE" : "OFFLINE"))
                .toList();
    }

    RouterTable routerTable(AnalyticsQuery q) {
        Map<Long, BigDecimal> revenue = repository.revenueByRouter(q);
        BigDecimal total = revenue.values().stream().reduce(zero(), BigDecimal::add);
        BigDecimal attributed = zero();
        List<RouterPerformance> rows = new ArrayList<>();
        for (AnalyticsReportRepository.RouterRow r : repository.routers(q)) {
            BigDecimal earned = revenue.getOrDefault(r.deviceId(), zero());
            attributed = attributed.add(earned);
            rows.add(new RouterPerformance(r.deviceId(), r.name(),
                    r.online() == null ? "UNKNOWN" : r.online() ? "ONLINE" : "OFFLINE",
                    r.lastSeenAt() == null ? null : r.lastSeenAt().atZone(BusinessTime.EAT_ZONE).toInstant(),
                    r.subscribers(), str(earned), q.currency(), r.sessions(), r.bytes(),
                    total.signum() <= 0 ? "0.00" : share(earned, total)));
        }
        rows.sort((a, b) -> new BigDecimal(b.revenueAmount()).compareTo(new BigDecimal(a.revenueAmount())));
        // with one router selected, "unattributed" would be every other router's revenue: not reported
        return new RouterTable(rows, str(total), q.routerId() == null ? str(total.subtract(attributed)) : null,
                q.currency());
    }

    // ------------------------------------------------------------------ helpers

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2);
    }

    static String str(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static BigDecimal divide(BigDecimal amount, long by) {
        return amount.divide(BigDecimal.valueOf(by), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal percent(long part, long whole) {
        return BigDecimal.valueOf(part * 100L).divide(BigDecimal.valueOf(whole), 2, RoundingMode.HALF_UP);
    }

    /** Share of a total as a percentage string; "0.00" when the total is zero or negative. */
    static String share(BigDecimal part, BigDecimal total) {
        if (total == null || total.signum() <= 0) {
            return "0.00";
        }
        return part.multiply(BigDecimal.valueOf(100)).divide(total, 2, RoundingMode.HALF_UP).toPlainString();
    }

    /** Change against the comparison value as a percentage string; null when there is nothing to compare with. */
    static String delta(BigDecimal current, BigDecimal previous) {
        if (previous.signum() == 0) {
            return null;
        }
        return current.subtract(previous).multiply(BigDecimal.valueOf(100))
                .divide(previous.abs(), 2, RoundingMode.HALF_UP).toPlainString();
    }

    static String comparison(BigDecimal current, BigDecimal previous) {
        if (previous.signum() == 0) {
            return "NO_PREVIOUS";
        }
        int c = current.compareTo(previous);
        return c > 0 ? "UP" : c < 0 ? "DOWN" : "FLAT";
    }

    private static String offset(AnalyticsQuery q, Bucket bucket) {
        return q.zoned(bucket.start()).toOffsetDateTime().toString();
    }

    static ApiException conflict(String message) {
        return new ApiException(message, HttpStatus.CONFLICT);
    }
}
