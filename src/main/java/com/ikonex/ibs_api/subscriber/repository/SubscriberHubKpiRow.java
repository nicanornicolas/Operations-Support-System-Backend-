package com.ikonex.ibs_api.subscriber.repository;

public record SubscriberHubKpiRow(
        long allUsers,
        long online,
        long active,
        long grace,
        long expired,
        long suspended,
        long expiringIn7Days,
        long newThisWeek
) {
}
