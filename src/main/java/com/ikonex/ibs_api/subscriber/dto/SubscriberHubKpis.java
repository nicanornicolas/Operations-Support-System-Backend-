package com.ikonex.ibs_api.subscriber.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@Schema(description = "Subscriber hub KPIs. Scope: every subscriber matching the tenant scope (companyId) and "
        + "search, IGNORING statusFilter and pagination, so the KPI cards stay stable while the table is "
        + "filtered or paged. With statusFilter empty, allUsersCount == rows.totalElements. With a statusFilter, "
        + "rows.totalElements == the matching statusCounts entry.")
public class SubscriberHubKpis {
    @Schema(description = "Subscribers in scope.")
    private long allUsersCount;
    @Schema(description = "Subscribers in scope whose expiry date is within the next 7 Nairobi days (tomorrow through today+7).")
    private long expiringIn7DaysCount;
    @Schema(description = "Subscribers in scope created in the last 7 Nairobi days including today.")
    private long newThisWeekCount;
    @Schema(description = "onlineCount / allUsersCount * 100, one decimal. Denominator is ALL subscribers in scope "
            + "(not only those entitled to a session). 0.0 when allUsersCount is 0.")
    private double onlinePercentage;
    @Schema(description = "Subscribers in scope with isOnline == true.")
    private long onlineCount;
    @Schema(description = "Subscribers in scope in GRACE.")
    private long atRiskCount;
    @Schema(description = "Subscribers in scope per lifecycle status; the four values sum to allUsersCount.")
    private StatusCounts statusCounts;

    @Data
    @Builder
    public static class StatusCounts {
        private long active;
        private long grace;
        private long expired;
        private long suspended;
    }
}
