package com.ikonex.ibs_api.tv.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
public class TvDeviceVerifyResponse {
    private Boolean eligible;
    private ExistingCustomer existingCustomer;
    private Long nearestStationId;
    private List<TvPackageOption> recommendedPackages;
    private List<String> softWarnings;

    @Data
    @Builder
    public static class ExistingCustomer {
        private Long id;
        private String name;
        private BigDecimal pendingTvCredits;
    }
}
