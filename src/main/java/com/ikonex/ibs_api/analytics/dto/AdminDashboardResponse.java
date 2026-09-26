package com.ikonex.ibs_api.analytics.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * GET /api/v1/dashboard/admin (BACKEND_API_CONCERNS #1, #2).
 */
@Data
@Builder
@Schema(description = "Admin dashboard. Replaces the frontend's multi-call admin data source; the operations cockpit "
        + "(/dashboard/operations-cockpit) is unchanged and remains the operations page's source.\n\n"
        + "Unavailable vs zero: a metric the backend has no data source for is JSON null AND listed in "
        + "unavailableMetrics with a reason. 0 / \"0.00\" is always a real measured zero. If one section's source fails "
        + "at request time, that section object is null and listed with reason SOURCE_ERROR. dataStatus is COMPLETE when "
        + "unavailableMetrics is empty, otherwise PARTIAL. If the data source itself fails, the endpoint returns HTTP 503 "
        + "with message DASHBOARD_UNAVAILABLE and data.requestId instead of a zero-filled body.\n\n"
        + "Money: decimal strings, scale 2, in `currency` (KES). Revenue is general-ledger revenue (credits to 4xxx "
        + "accounts, posted only after a committed payment callback), never package catalog prices.")
public class AdminDashboardResponse {

    @Schema(description = "COMPLETE or PARTIAL (see unavailableMetrics).", allowableValues = {"COMPLETE", "PARTIAL"})
    private String dataStatus;
    private List<UnavailableMetric> unavailableMetrics;
    @Schema(description = "When the snapshot was computed, UTC instant.")
    private Instant generatedAt;
    @Schema(description = "Effective company code; null = all companies (SYSADMIN only).", nullable = true)
    private String companyId;
    private Period period;
    private Customers customers;
    private Packages packages;
    private Devices devices;
    private Revenue revenue;
    private Alerts alerts;
    private Operations operations;
    @Schema(description = "Last 12 calendar months (Nairobi), oldest first, current month last (month to date).")
    private List<RevenueTrendPoint> revenueTrend;
    @Schema(description = "Last 12 calendar months, oldest first: subscribers existing at each month end.")
    private List<SubscriberGrowthPoint> subscriberGrowth;

    @Data
    @Builder
    public static class UnavailableMetric {
        @Schema(example = "alerts.fraudAlerts")
        private String metric;
        @Schema(example = "NO_DATA_SOURCE")
        private String reason;
    }

    @Data
    @Builder
    @Schema(description = "Primary reporting period (month to date). Business days are Africa/Nairobi calendar days; "
            + "from/to are inclusive date-only values.")
    public static class Period {
        private LocalDate from;
        private LocalDate to;
        @Schema(example = "Africa/Nairobi")
        private String timezone;
        @Schema(example = "KES")
        private String currency;
        @Schema(description = "Window of revenue.daily (today).")
        private Window daily;
        @Schema(description = "Window of revenue.weekly (last 7 days including today).")
        private Window weekly;
        @Schema(description = "Window of revenue.monthly / collected / failedPayments (month to date).")
        private Window monthly;
    }

    @Data
    @Builder
    public static class Window {
        private LocalDate from;
        private LocalDate to;
    }

    @Data
    @Builder
    @Schema(description = "Subscriber counts (customer accounts only, staff excluded). active = lifecycle ACTIVE or GRACE; "
            + "inactive = EXPIRED or SUSPENDED; pppoe = subscribers owning a PPPoE account.")
    public static class Customers {
        private long total;
        private long active;
        private long inactive;
        private long pppoe;
    }

    @Data
    @Builder
    @Schema(description = "Catalog counts in scope: the company's net_packages plus PPPoE packages used by its accounts "
            + "(all PPPoE packages for SYSADMIN). active uses each catalog's active flag.")
    public static class Packages {
        private long total;
        private long active;
        private long inactive;
    }

    @Data
    @Builder
    @Schema(description = "From the NAS router list (same rules as /provisioning/nas-routers). online = ONLINE + DEGRADED, "
            + "offline = OFFLINE, healthyRouters = ONLINE; NOT_PROVISIONED rows count only in total and notProvisioned.")
    public static class Devices {
        private long total;
        private long online;
        private long offline;
        private long healthyRouters;
        private long degraded;
        private long notProvisioned;
    }

    @Data
    @Builder
    public static class Revenue {
        @DecimalString
        @Schema(description = "GL revenue today.", example = "12500.00")
        private BigDecimal daily;
        @DecimalString
        @Schema(description = "GL revenue, last 7 days including today.")
        private BigDecimal weekly;
        @DecimalString
        @Schema(description = "GL revenue, month to date.")
        private BigDecimal monthly;
        @DecimalString
        @Schema(description = "Not available: the ledger does not attribute revenue by current account lifecycle.", nullable = true)
        private BigDecimal active;
        @DecimalString
        @Schema(description = "Not available, same reason as active.", nullable = true)
        private BigDecimal inactive;
        @DecimalString
        @Schema(description = "Invoice amounts due from the 1st of the month through today (month to date, the "
                + "monthly window), not the whole calendar month.")
        private BigDecimal expected;
        @DecimalString
        @Schema(description = "Payments actually received in the monthly window (payment tables: PPPoE COMPLETED, "
                + "hotspot/TV COMPLETED or PAID_*). Can differ from monthly GL revenue while postings are pending.")
        private BigDecimal collected;
        @DecimalString
        @Schema(description = "All UNPAID invoice amounts in scope as of now (not windowed).")
        private BigDecimal outstanding;
        @Schema(description = "Failed payment attempts in the monthly window (PPPoE FAILED/CANCELLED, hotspot/TV FAILED*/INITIATION_FAILED).")
        private long failedPayments;
        @DecimalString
        @Schema(description = "GL hotspot revenue (4100), month to date.")
        private BigDecimal hotspot;
        @DecimalString
        @Schema(description = "GL PPPoE revenue (4200), month to date.")
        private BigDecimal pppoe;
        @DecimalString
        @Schema(description = "GL TV revenue (4130 or service_type TV), month to date.")
        private BigDecimal tv;
        @DecimalString
        @Schema(description = "Not available: would require catalog prices, which the contract forbids for revenue.", nullable = true)
        private BigDecimal suspendedRevenueLoss;
        @Schema(example = "KES")
        private String currency;
    }

    @Data
    @Builder
    @Schema(description = "Alert counters. Windowed counters use the monthly window unless stated.")
    public static class Alerts {
        @Schema(description = "Routers with status OFFLINE now.")
        private long offlineRouters;
        @Schema(description = "Routers whose latest telemetry shows CPU >= 85% now.")
        private long highCpuRouters;
        @Schema(description = "Routers whose latest telemetry shows memory used >= 90% now.")
        private long highMemoryRouters;
        @Schema(description = "Subscribers whose expiry is within the next 7 Nairobi days.")
        private long expiringCustomers;
        @Schema(description = "Subscribers currently EXPIRED.")
        private long expiredAccounts;
        @Schema(description = "RADIUS Access-Reject records for PPPoE users in the monthly window.")
        private long failedPppoeSessions;
        @Schema(description = "Hotspot sessions with status FAILED created in the monthly window.")
        private long failedHotspotSessions;
        @Schema(description = "Not available: no congestion signal is collected.", nullable = true)
        private Long networkCongestion;
        @Schema(description = "Open tickets whose SLA deadline has passed, now.")
        private long slaBreaches;
        @Schema(description = "M-Pesa callbacks that matched no payment in the monthly window. Not attributable to a "
                + "company, so null for company-scoped callers (listed in unavailableMetrics).", nullable = true)
        private Long failedPaymentCallbacks;
        @Schema(description = "SMS messages with a FAILED status sent in the monthly window.")
        private long smsFailures;
        @Schema(description = "Not available: no fraud detection exists.", nullable = true)
        private Long fraudAlerts;
        @Schema(description = "Not available: no bandwidth alerting exists.", nullable = true)
        private Long bandwidthAlerts;
    }

    @Data
    @Builder
    public static class Operations {
        @Schema(description = "Open PPPoE sessions now (same source as /sessions/live).")
        private long activePppoeSessions;
        @Schema(description = "Active hotspot sessions now.")
        private long activeHotspotSessions;
        @Schema(description = "Not available: routers report no throughput telemetry.", nullable = true)
        private BigDecimal currentBandwidthMbps;
        @Schema(description = "Not available: routers report no throughput telemetry.", nullable = true)
        private BigDecimal peakBandwidthMbps;
        @Schema(description = "Not available: no uptime history is stored.", nullable = true)
        private BigDecimal uptimePercentage;
        @Schema(description = "30-day churn %: PPPoE accounts active 30 days ago with no subscription reaching today, "
                + "over accounts active 30 days ago. null when none were active.", nullable = true)
        private BigDecimal churnRate;
        @Schema(description = "Open (not CLOSED/RESOLVED) support tickets now.")
        private long supportTickets;
    }

    @Data
    @Builder
    public static class RevenueTrendPoint {
        @Schema(description = "Month as YYYY-MM.", example = "2026-09")
        private String period;
        @DecimalString
        @Schema(description = "GL revenue in the month.")
        private BigDecimal revenue;
        @DecimalString
        @Schema(description = "Payments received in the month.")
        private BigDecimal collected;
    }

    @Data
    @Builder
    public static class SubscriberGrowthPoint {
        @Schema(example = "2026-09")
        private String period;
        private long subscriberCount;
    }
}
