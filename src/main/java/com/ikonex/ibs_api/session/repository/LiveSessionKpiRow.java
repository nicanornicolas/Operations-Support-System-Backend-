package com.ikonex.ibs_api.session.repository;

public record LiveSessionKpiRow(
        long currentlyConnected,
        long pppoeCount,
        long hotspotCount,
        String downloadBytesTotal,
        String uploadBytesTotal,
        String totalBytesTotal
) {
}
