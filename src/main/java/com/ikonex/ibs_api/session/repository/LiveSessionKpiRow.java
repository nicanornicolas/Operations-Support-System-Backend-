package com.ikonex.ibs_api.session.repository;

public record LiveSessionKpiRow(
        long currentlyConnected,
        long pppoeCount,
        long hotspotCount,
        long tvCount,
        long paidNotConnected,
        long lostContact,
        long offline,
        long sessionsWithoutCounters,
        String downloadBytesTotal,
        String uploadBytesTotal,
        String totalBytesTotal
) {
}
