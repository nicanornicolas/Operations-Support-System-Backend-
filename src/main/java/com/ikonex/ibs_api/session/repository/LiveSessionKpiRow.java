package com.ikonex.ibs_api.session.repository;

public record LiveSessionKpiRow(
        long currentlyConnected,
        long pppoeCount,
        long hotspotCount,
        long paidNotConnected,
        long lostContact,
        String downloadBytesTotal,
        String uploadBytesTotal,
        String totalBytesTotal
) {
}
