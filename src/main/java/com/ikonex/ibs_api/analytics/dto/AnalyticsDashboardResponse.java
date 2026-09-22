package com.ikonex.ibs_api.analytics.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Unified analytics dashboard payload")
public class AnalyticsDashboardResponse {

    @Schema(description = "Top-level dashboard KPI values")
    private Kpis kpis;

    @Schema(description = "Daily payment revenue trend for the last 30 days")
    private PaymentsTrend paymentsTrend;

    @Schema(description = "Revenue, expense, and profit trend points")
    private PaymentsVsExpenses paymentsVsExpenses;

    @Schema(description = "Top packages by completed PPPoE payment revenue in the last 30 days")
    private List<TopPackage> topPackages;

    @Schema(description = "Top customers by completed payment value in the last 30 days")
    private List<TopCustomer> topCustomers;

    @Schema(description = "Revenue split by GL revenue bucket in the last 30 days")
    private List<RevenueMixItem> revenueMix;

    @Schema(description = "Completed PPPoE payment split by payment method in the last 30 days")
    private List<PaymentMethodMixItem> paymentMethodsMix;

    @Schema(description = "Latest router performance snapshots")
    private List<RouterPerformanceItem> routerPerformance;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Kpis {
        @Schema(description = "Revenue from existing payment summary for the last 30 days")
        private BigDecimal revenue30d;
        @Schema(description = "Profit from existing P/L service for the last 30 days")
        private BigDecimal profit30d;
        @Schema(description = "Profit margin percentage for the last 30 days")
        private BigDecimal marginPct;
        @Schema(description = "Total subscribers in users")
        private Long subscriberCount;
        @Schema(description = "Active PPPoE subscription count")
        private Long activeSubscriptionCount;
        @Schema(description = "30-day churn rate percentage")
        private BigDecimal churnRate30d;
        @Schema(description = "Highest revenue package name for the last 30 days")
        private String topPackageName;
        @Schema(description = "Average revenue per subscriber for the last 30 days")
        private BigDecimal arpu30d;
        @Schema(description = "Average days from invoice creation to payment")
        private BigDecimal avgDaysToPay;
        @Schema(description = "Open invoice amount created in the last 30 days")
        private BigDecimal uncollectedInvoices30d;
        @Schema(description = "Bad-debt GL expense amount for the last 30 days")
        private BigDecimal badDebtExpense30d;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentsTrend {
        @Schema(description = "Payment trend points")
        private List<PaymentTrendPoint> points;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentTrendPoint {
        @Schema(description = "Point date")
        private LocalDate date;
        @Schema(description = "Completed payment revenue")
        private BigDecimal revenue;
        @Schema(description = "Successful payment count")
        private Long paymentCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentsVsExpenses {
        @Schema(description = "P/L trend points")
        private List<PaymentsVsExpensesPoint> points;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentsVsExpensesPoint {
        private LocalDate date;
        private BigDecimal revenue;
        private BigDecimal expense;
        private BigDecimal profit;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TopPackage {
        private String packageId;
        private String packageName;
        private BigDecimal revenue30d;
        private Long newSubs30d;
        private BigDecimal sharePct;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TopCustomer {
        private String customerId;
        private BigDecimal totalPaid;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RevenueMixItem {
        private String code;
        private String bucket;
        private BigDecimal totalAmount;
        private BigDecimal sharePct;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentMethodMixItem {
        private String method;
        private Long count;
        private BigDecimal totalAmount;
        private BigDecimal sharePct;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RouterPerformanceItem {
        private String routerName;
        private Integer activeSessions;
        private BigDecimal dataTransferredGb;
        private BigDecimal healthScore;
        private Integer latencyMs;
        private Integer cpuUsage;
        private Long freeMemory;
        private Long totalMemory;
        private LocalDateTime snapshotAt;
    }
}
