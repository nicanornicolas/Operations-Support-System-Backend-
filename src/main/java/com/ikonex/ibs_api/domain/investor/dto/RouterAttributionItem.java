package com.ikonex.ibs_api.domain.investor.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record RouterAttributionItem(
    UUID routerId,
    String routerName,
    String stationName,
    BigDecimal hotspotRevenue,
    Integer pppoeSubscribers,
    BigDecimal totalAttributedRevenue
) {
}
