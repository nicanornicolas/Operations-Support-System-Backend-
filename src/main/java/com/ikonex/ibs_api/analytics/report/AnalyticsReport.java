package com.ikonex.ibs_api.analytics.report;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Response shapes of the analytics report.
 * <p>
 * Conventions: money is a decimal string at scale 2 in {@code context.currency};
 * percentages are decimal strings where "0.21" means 0.21%; traffic is whole bytes;
 * durations are seconds; a count is a number. Null means "not measured" and comes with
 * the panel's status; 0 is always a measured zero.
 */
public final class AnalyticsReport {

    private AnalyticsReport() {
    }

    public static final String AVAILABLE = "AVAILABLE";
    public static final String UNAVAILABLE = "UNAVAILABLE";
    public static final String NOT_CONFIGURED = "NOT_CONFIGURED";

    @Schema(description = "The resolved request: every filter as applied, so the same query parameters always "
            + "reproduce the same report. from/to and previousFrom/previousTo are calendar dates in timezone, "
            + "both ends inclusive.")
    public record Context(String companyId, Long routerId, String routerName, String service, String period,
                          LocalDate from, LocalDate to, LocalDate previousFrom, LocalDate previousTo,
                          String timezone, String currency, String interval, Instant generatedAt) {
    }

    @Schema(description = "One panel. status AVAILABLE: data is set (an empty list means nothing qualified). "
            + "UNAVAILABLE: it could not be computed; reason is a stable code. NOT_CONFIGURED: its source feature "
            + "is switched off; message says how to switch it on.")
    public record Panel<T>(String status, String reason, String message, T data) {

        public static <T> Panel<T> of(T data) {
            return new Panel<>(AVAILABLE, null, null, data);
        }

        public static <T> Panel<T> unavailable(String reason, String message) {
            return new Panel<>(UNAVAILABLE, reason, message, null);
        }

        public static <T> Panel<T> notConfigured(String reason, String message) {
            return new Panel<>(NOT_CONFIGURED, reason, message, null);
        }
    }

    public record Unavailable(String metric, String reason) {
    }

    // ------------------------------------------------------------------ summary

    public record ActiveSubscribers(long count, long newInPeriod) {
    }

    public record Money(String amount, String currency) {
    }

    @Schema(description = "Money received in the last windowDays days divided by the customers who paid in them. "
            + "Always the rolling window, whatever period is selected.")
    public record Arpu(String amount, String currency, int windowDays, long payingSubscribers) {
    }

    @Schema(description = "RADIUS sessions started in the period. averageDurationSeconds is null when none has "
            + "reported a duration; a session still open counts with the duration it last reported.")
    public record Sessions(long count, Long averageDurationSeconds) {
    }

    public record DataUsage(long totalBytes, long downloadBytes, long uploadBytes) {
    }

    public record OnlineNow(long openSessionCount, Instant asOf, int refreshSeconds) {
    }

    @Schema(description = "Payments received in the period (PPPoE COMPLETED, hotspot/TV COMPLETED or PAID_*).")
    public record Payments(long count) {
    }

    @Schema(description = "Open invoices past their due date as of today: a current balance, not a period total.")
    public record OverdueInvoices(String amount, String currency, long invoiceCount, Instant asOf) {
    }

    public record Kpis(Panel<ActiveSubscribers> activeSubscribers, Panel<Money> revenue, Panel<Arpu> arpu,
                       Panel<Sessions> sessions, Panel<DataUsage> dataUsage, Panel<OnlineNow> onlineNow,
                       Panel<Payments> payments, Panel<OverdueInvoices> overdue) {
    }

    public record MoneyPoint(String bucketStart, String label, String currentAmount, String previousBucketStart,
                             String previousAmount, String expenseAmount, long paymentCount) {
    }

    @Schema(description = "General-ledger revenue per bucket against the comparison dates, bucket by bucket. "
            + "The service filter applies here. Expenses and net are set only for service ALL. deltaPercent is "
            + "null when the previous total is 0 (comparison = NO_PREVIOUS).")
    public record PaymentsTrend(String currentTotal, String previousTotal, String expenseTotal, String netTotal,
                                String deltaPercent, String comparison, long paymentCount, boolean expensesIncluded,
                                String currency, String interval, List<MoneyPoint> points) {
    }

    public record Summary(Context context, String dataStatus, List<Unavailable> unavailableMetrics, Kpis kpis,
                          Panel<PaymentsTrend> paymentsTrend) {
    }

    // ------------------------------------------------------------------ revenue

    public record RankedPackage(int rank, String packageId, String packageName, String service, String amount,
                                String currency, long subscribers, long paymentCount, String sharePercent) {
    }

    @Schema(description = "customerId is stable and, for hotspot customers, a hash of the phone number. "
            + "maskedPhone never holds a full number.")
    public record RankedCustomer(int rank, String customerId, String customerName, String service,
                                 String maskedPhone, String amount, String currency, long paymentCount) {
    }

    public record Ranking<T>(List<T> rows, int limit) {
    }

    public record MixRow(String code, String label, String amount, String sharePercent, long count,
                         String averageAmount) {
    }

    public record Mix(String totalAmount, String currency, List<MixRow> rows) {
    }

    public record PromptOutcome(String code, String label, long count, String amount) {
    }

    @Schema(description = "M-Pesa prompts that did not end in a payment. promptCount is every prompt sent in the "
            + "period; 0 means none was sent.")
    public record FailedMpesa(String notPaidAmount, String currency, long failedCount, long promptCount,
                              List<PromptOutcome> outcomes) {
    }

    public record HeatCell(int isoWeekday, int hour, long count) {
    }

    @Schema(description = "A 7 x 24 grid: isoWeekday 1 (Monday) to 7, hour 0 to 23 in context.timezone, every cell "
            + "present. A cell covers one hour. sufficient = false: too few samples to read a pattern from.")
    public record Heatmap(List<HeatCell> cells, long max, long total, long sampleCount, long minimumSamples,
                          boolean sufficient) {
    }

    public record Revenue(Context context, String dataStatus, List<Unavailable> unavailableMetrics,
                          Panel<Ranking<RankedPackage>> topPackages, Panel<Ranking<RankedCustomer>> topCustomers,
                          Panel<Mix> revenueMix, Panel<Mix> paymentMethods, Panel<FailedMpesa> failedMpesa,
                          Panel<Heatmap> paymentTimes) {
    }

    // -------------------------------------------------------------- subscribers

    public record CountPoint(String bucketStart, String label, long current, String previousBucketStart,
                             long previous) {
    }

    public record CountTrend(long currentTotal, long previousTotal, String deltaPercent, String comparison,
                             Long peak, String interval, List<CountPoint> points) {
    }

    public record CountRow(String code, String label, long count) {
    }

    @Schema(description = "Current counts, as of asOf. total is the sum of the rows.")
    public record Breakdown(long total, Instant asOf, List<CountRow> rows) {
    }

    @Schema(description = "Active subscribers whose plan runs out within the horizon, counted from now. "
            + "cumulative = true: within14Days includes within7Days.")
    public record ExpiringSoon(long within7Days, long within14Days, long within30Days, boolean cumulative,
                               Instant asOf) {
    }

    @Schema(description = "Of the plans that ran out in the period, how soon the same customer bought again. "
            + "ratePercent is null when no plan ran out.")
    public record RenewalRate(long expiredPlans, long renewedPlans, String ratePercent, List<CountRow> buckets) {
    }

    @Schema(description = "Customers who paid in the period. A hotspot customer is a phone number.")
    public record RepeatBuyers(long payingCustomers, long repeatCustomers, String repeatPercent,
                               String purchasesPerCustomer, String spendPerCustomer, String currency) {
    }

    public record Subscribers(Context context, String dataStatus, List<Unavailable> unavailableMetrics,
                              Panel<CountTrend> newSubscribers, Panel<Breakdown> byType, Panel<Breakdown> lifecycle,
                              Panel<ExpiringSoon> expiringSoon, Panel<RenewalRate> renewalRate,
                              Panel<RepeatBuyers> repeatBuyers) {
    }

    // ------------------------------------------------------------------ network

    public record BytesPoint(String bucketStart, String label, long currentBytes, String previousBucketStart,
                             long previousBytes) {
    }

    public record BytesTrend(long currentBytes, long previousBytes, String deltaPercent, String comparison,
                             String interval, List<BytesPoint> points) {
    }

    public record PlanUsage(int rank, String planId, String planName, String service, long bytes,
                            Long previousBytes, String deltaPercent) {
    }

    @Schema(description = "userId is stable and never a phone number; userName is an account name, a masked "
            + "phone number or a masked device address.")
    public record Talker(int rank, String userId, String userName, String service, String routerName, long bytes,
                         long sessions) {
    }

    public record RouterDowntime(long routerIdxno, Long routerId, String routerName, long downtimeSeconds,
                                 long outageCount, boolean ongoing) {
    }

    public record Downtime(long totalSeconds, List<RouterDowntime> routers) {
    }

    public record Network(Context context, String dataStatus, List<Unavailable> unavailableMetrics,
                          Panel<CountTrend> activeSessions, Panel<BytesTrend> dataUsage,
                          Panel<DataUsage> uploadDownload, Panel<Ranking<PlanUsage>> usageByPlan,
                          Panel<Ranking<Talker>> topTalkers, Panel<Heatmap> trafficHeatmap,
                          Panel<Downtime> routerDowntime) {
    }

    // ------------------------------------------------------------------ routers

    @Schema(description = "routerId is the id every analytics filter takes. status is the last health check: "
            + "ONLINE, OFFLINE or UNKNOWN. revenueSharePercent is this router's share of all revenue in the "
            + "period, including revenue that names no router.")
    public record RouterPerformance(long routerId, String routerName, String status, Instant lastSeenAt,
                                    long subscriberCount, String revenueAmount, String currency, long sessionCount,
                                    long dataTransferredBytes, String revenueSharePercent) {
    }

    public record RouterTable(List<RouterPerformance> rows, String totalRevenue, String unattributedRevenue,
                              String currency) {
    }

    public record Routers(Context context, String dataStatus, List<Unavailable> unavailableMetrics,
                          Panel<RouterTable> performance) {
    }

    public record RouterOption(long routerId, String routerName, String status) {
    }

    // ------------------------------------------------------------------ targets

    @Schema(description = "A monthly goal and how far the month has got. targetId and value are null until a "
            + "target is set. suggestedValue is the average of the three months before. progressPercent can pass "
            + "100. unit is the currency code for money, COUNT otherwise.")
    public record Target(String targetId, String metric, String month, Long routerId, String value, String unit,
                         String achieved, String progressPercent, String suggestedValue, Instant updatedAt,
                         String updatedBy, boolean editable) {
    }

    public record Targets(Context context, String month, List<Target> targets) {
    }
}
