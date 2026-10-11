package com.ikonex.ibs_api.analytics.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Unified analytics dashboard payload (GET /api/v1/analytics/unified).\n\n"
        + "Money: decimal strings at scale 2 in period.currency (KES); display as-is or use a decimal library, never "
        + "JavaScript Number arithmetic. Percentages: decimal strings at scale 2. Revenue is general-ledger revenue "
        + "(credits to 4xxx accounts after a committed payment callback), so it reconciles with the ledger. "
        + "Unavailable measures are JSON null and listed in unavailableMetrics; 0 is always a measured zero.")
public class AnalyticsDashboardResponse {

    @Schema(description = "PARTIAL when a data source failed during this request (unavailableMetrics entries with "
            + "reason SOURCE_ERROR), otherwise COMPLETE. Measures that are undefined for the data (e.g. no paid "
            + "invoices) are listed but do not make the status PARTIAL.", allowableValues = {"COMPLETE", "PARTIAL"})
    private String dataStatus;

    private List<AdminDashboardResponse.UnavailableMetric> unavailableMetrics;

    @Schema(description = "When this payload was computed, UTC instant.")
    private Instant generatedAt;

    @Schema(description = "Effective company; null = all companies (SYSADMIN only).", nullable = true)
    private String companyId;

    @Schema(description = "The 30-day window every *30d value uses, and the previous window used for comparisons.")
    private Period period;

    @Schema(description = "Top-level dashboard KPI values")
    private Kpis kpis;

    @Schema(description = "Daily GL revenue for the current 30-day window, aligned day by day with the previous 30 days")
    private PaymentsTrend paymentsTrend;

    @Schema(description = "Monthly GL revenue, expense and profit for the last 12 calendar months")
    private PaymentsVsExpenses paymentsVsExpenses;

    @Schema(description = "Top PPPoE packages by GL revenue in the window")
    private List<TopPackage> topPackages;

    @Schema(description = "Top customers by completed PPPoE payments in the window")
    private List<TopCustomer> topCustomers;

    @Schema(description = "GL revenue split by bucket in the window")
    private List<RevenueMixItem> revenueMix;

    @Schema(description = "Payments received in the window split by payment method (payment tables)")
    private List<PaymentMethodMixItem> paymentMethodsMix;

    @Schema(description = "Per-router performance, revenue attribution and traffic")
    private List<RouterPerformanceItem> routerPerformance;

    @Schema(description = "GL revenue in the window with no device attribution (postings without router_id). "
            + "sum(routerPerformance.revenueAmount) + unattributedRevenue = kpis.revenue30d. null when "
            + "routerPerformance could not be computed.", nullable = true)
    @DecimalString
    private BigDecimal unattributedRevenue;

    @Schema(description = "The report for the requested period, router, service and interval: the resolved "
            + "context, the eight KPIs and the payments trend. This is what the period, from, to, routerId, service "
            + "and interval parameters change. The fields above keep their fixed 30-day meaning and are null when "
            + "the request sent legacy=false.")
    private com.ikonex.ibs_api.analytics.report.AnalyticsReport.Summary report;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Period {
        @Schema(description = "First day of the current window (Nairobi date, inclusive).")
        private LocalDate from;
        @Schema(description = "Last day of the current window (today, inclusive).")
        private LocalDate to;
        private LocalDate previousFrom;
        private LocalDate previousTo;
        @Schema(example = "Africa/Nairobi")
        private String timezone;
        @Schema(example = "KES")
        private String currency;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Kpis {
        @DecimalString
        @Schema(description = "GL revenue in the window")
        private BigDecimal revenue30d;
        @DecimalString
        @Schema(description = "GL revenue minus GL expenses (5xxx-7xxx) in the window")
        private BigDecimal profit30d;
        @DecimalString
        @Schema(description = "profit30d / revenue30d * 100; \"0.00\" when revenue is zero")
        private BigDecimal marginPct;
        @Schema(description = "Subscribers in scope (customer accounts, staff excluded); null on SOURCE_ERROR", nullable = true)
        private Long subscriberCount;
        @Schema(description = "ACTIVE PPPoE subscriptions in scope")
        private Long activeSubscriptionCount;
        @DecimalString
        @Schema(description = "30-day churn %: PPPoE accounts active at window start with no subscription reaching "
                + "today, over accounts active at window start. null when none were active.", nullable = true)
        private BigDecimal churnRate30d;
        @Schema(description = "Highest GL revenue package in the window", nullable = true)
        private String topPackageName;
        @DecimalString
        @Schema(description = "revenue30d / subscriberCount; null when there are no subscribers", nullable = true)
        private BigDecimal arpu30d;
        @DecimalString
        @Schema(description = "Mean days from invoice creation to payment, invoices created in the window; null when none paid", nullable = true)
        private BigDecimal avgDaysToPay;
        @DecimalString
        @Schema(description = "Open invoice amount among invoices created in the window")
        private BigDecimal uncollectedInvoices30d;
        @DecimalString
        @Schema(description = "Bad-debt GL expense in the window")
        private BigDecimal badDebtExpense30d;
        @DecimalString
        @Schema(description = "Mean duration in minutes of RADIUS sessions that ended in the window; null when none ended",
                nullable = true)
        private BigDecimal avgSessionDurationMinutes30d;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentsTrend {
        @Schema(example = "KES")
        private String unit;
        @Schema(example = "DAY")
        private String interval;
        @DecimalString
        @Schema(description = "Sum of points[].currentRevenue")
        private BigDecimal periodTotal;
        @DecimalString
        @Schema(description = "Sum of points[].previousRevenue")
        private BigDecimal previousPeriodTotal;
        @DecimalString
        @Schema(description = "(periodTotal - previousPeriodTotal) / previousPeriodTotal * 100; null when the previous "
                + "period had no revenue (growth from zero is undefined)", nullable = true)
        private BigDecimal deltaPercent;
        @Schema(description = "One point per day, 30 points, oldest first. Point i of the previous period is aligned with point i.")
        private List<PaymentTrendPoint> points;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentTrendPoint {
        @Schema(description = "Day in the current window")
        private LocalDate date;
        @DecimalString
        @Schema(description = "Same as currentRevenue (kept for existing clients)")
        private BigDecimal revenue;
        @DecimalString
        private BigDecimal currentRevenue;
        @Schema(description = "Aligned day in the previous window (date - 30 days)")
        private LocalDate previousDate;
        @DecimalString
        private BigDecimal previousRevenue;
        @Schema(description = "Number of GL revenue postings (one per settled payment) on this day")
        private Long paymentCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentsVsExpenses {
        @Schema(example = "MONTH")
        private String interval;
        private List<PaymentsVsExpensesPoint> points;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentsVsExpensesPoint {
        @Schema(description = "First day of the month")
        private LocalDate date;
        @DecimalString
        private BigDecimal revenue;
        @DecimalString
        private BigDecimal expense;
        @DecimalString
        private BigDecimal profit;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TopPackage {
        private String packageId;
        private String packageName;
        @DecimalString
        private BigDecimal revenue30d;
        private Long newSubs30d;
        @DecimalString
        private BigDecimal sharePct;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TopCustomer {
        @Schema(description = "users.idxno of the account owner")
        private String customerId;
        private String customerName;
        @DecimalString
        private BigDecimal totalPaid;
        private Long paymentCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RevenueMixItem {
        @Schema(description = "GL account code: 4200 PPPoE, 4100 hotspot (also generic revenue), 4130 TV, OTHER = any other 4xxx.")
        private String code;
        @Schema(allowableValues = {"pppoe", "hotspot", "tv_revenue", "other_revenue"})
        private String bucket;
        @DecimalString
        private BigDecimal totalAmount;
        @DecimalString
        private BigDecimal sharePct;
        @Schema(description = "Number of GL revenue postings in the bucket")
        private Long count;
        @DecimalString
        @Schema(description = "totalAmount / count; null when count is 0", nullable = true)
        private BigDecimal averageAmount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentMethodMixItem {
        private String method;
        private Long count;
        @DecimalString
        private BigDecimal totalAmount;
        @DecimalString
        private BigDecimal sharePct;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RouterPerformanceItem {
        @Schema(description = "network_routers.idxno; null when not provisioned", nullable = true)
        private Long routerId;
        @Schema(description = "network_device.id; null for a router with no device record", nullable = true)
        private Long deviceId;
        private String routerName;
        private Integer activeSessions;
        @DecimalString
        @Schema(description = "GB (10^9 bytes) of RADIUS traffic for sessions that started on this NAS in the window. "
                + "Source: RADIUS accounting, not SNMP. null when the router has no NAS IP to attribute sessions to.",
                nullable = true)
        private BigDecimal dataTransferredGb;
        @DecimalString
        @Schema(description = "0-100 from the latest telemetry; null when telemetryStatus is UNAVAILABLE", nullable = true)
        private BigDecimal healthScore;
        @Schema(nullable = true)
        private Integer latencyMs;
        @Schema(nullable = true)
        private Integer cpuUsage;
        @Schema(nullable = true)
        private Long freeMemory;
        @Schema(nullable = true)
        private Long totalMemory;
        @Schema(description = "Latest telemetry snapshot time, UTC instant", nullable = true)
        private Instant snapshotAt;
        @Schema(allowableValues = {"LIVE", "STALE", "UNAVAILABLE"})
        private String telemetryStatus;
        @Schema(description = "Same as snapshotAt", nullable = true)
        private Instant telemetrySampledAt;
        @DecimalString
        @Schema(description = "Attribution rule: GL revenue postings in the window whose device dimension "
                + "(account_postings.router_id, which stores network_device.id) is this row's deviceId. \"0.00\" when "
                + "the device earned nothing; null when the row has no deviceId.", nullable = true)
        private BigDecimal revenueAmount;
        @DecimalString
        @Schema(description = "revenueAmount / kpis.revenue30d * 100; null when revenueAmount is null", nullable = true)
        private BigDecimal revenueSharePercent;
    }
}
