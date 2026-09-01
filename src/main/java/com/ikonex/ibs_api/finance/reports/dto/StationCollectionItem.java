package com.ikonex.ibs_api.finance.reports.dto;

import java.math.BigDecimal;

public record StationCollectionItem(
    Long stationId,
    String stationName,
    BigDecimal hotspotCollections,
    BigDecimal pppoeCollections,
    BigDecimal totalCollections,
    Integer activeSubscribers
) {
}
