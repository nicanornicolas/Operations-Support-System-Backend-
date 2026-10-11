package com.ikonex.ibs_api.analytics.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Data
@Builder
@AllArgsConstructor
public class OperationsCockpitResponse {
    private String companyName;
    private String shiftName;
    /** Sessions online now across every service (same source as /sessions/live). */
    private long onlineSubscribersCount;
    /** Per-service split of onlineSubscribersCount; null when the live-session read failed. */
    private Long onlineHotspotCount;
    private Long onlinePppoeCount;
    private Long onlineTvCount;
    /** Currently valid PPPoE subscriptions. */
    private long activeSubscriptionsCount;
    /** Share of active PPPoE subscriptions online now, 0..100. Hotspot is excluded: it has no subscription base. */
    private double onlinePercentage;
    private double lastHourTrafficGb;
    private double revenueToday;
    /** Today so far against yesterday up to the same time of day; null when yesterday had no revenue by then. */
    private Double revenueTodayChangePercent;
    private double mobileMoneyRevenueToday;
    private long expiriesDue24hCount;
    private List<RenewalDueItem> renewalsDue;
    private List<RouterTrafficItem> routerTraffic;
    private List<WhatsNextItem> whatsNextQueue;
    private HeatmapSummary heatmap;
    private LivePaymentTicker liveTicker;
    /** Payments received today (confirmed by M-Pesa or completed); unpaid prompts are not counted. */
    private long todayEventsCount;
    private List<TodayRecentPayment> todayRecentPayments;
    private Integer smsCreditsCount;
    private boolean smsCreditLow;

    @Data
    @Builder
    @AllArgsConstructor
    public static class RenewalDueItem {
        private String accountUsername;
        private String phoneMasked;
        private LocalDate expiryDate;
        private BigDecimal amount;
    }

    @Data
    @Builder
    @AllArgsConstructor
    public static class RouterTrafficItem {
        private String routerName;
        private long activeSessions;
        private double dataTransferredGb;
        private double trafficSharePercent;
    }

    @Data
    @Builder
    @AllArgsConstructor
    public static class WhatsNextItem {
        private String id;
        private String type;
        private String title;
        private String description;
        private boolean isUrgent;
        private String actionUrl;
    }

    @Data
    @Builder
    @AllArgsConstructor
    public static class HeatmapCell {
        private int dayOfWeek;
        private int hourOfDay;
        private double volumeGb;
        private int intensity;
    }

    @Data
    @Builder
    @AllArgsConstructor
    public static class HeatmapSummary {
        private String peakHour;
        private String quietestHour;
        private String weekdayAvgGb;
        private String weekendAvgGb;
        private List<HeatmapCell> cells;
    }

    @Data
    @Builder
    @AllArgsConstructor
    public static class LivePaymentTicker {
        private double amount;
        private String account;
        private String timeAgo;
        private int healthyRouters;
        private int totalRouters;
    }

    @Data
    @Builder
    @AllArgsConstructor
    public static class TodayRecentPayment {
        private String id;
        private double amount;
        private String account;
        private String timeAgo;
    }
}
