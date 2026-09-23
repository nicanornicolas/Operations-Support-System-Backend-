package com.ikonex.ibs_api.subscriber.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@Schema(description = "Subscriber hub KPI counters.")
public class SubscriberHubKpis {
    private long allUsersCount;
    private long expiringIn7DaysCount;
    private long newThisWeekCount;
    private double onlinePercentage;
    private long onlineCount;
    private long atRiskCount;
}
