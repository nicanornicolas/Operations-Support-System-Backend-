package com.ikonex.ibs_api.subscriber.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;
import org.springframework.data.domain.Page;

@Data
@Builder
@Schema(description = "Unified subscriber hub response.")
public class SubscriberHubResponse {
    @Schema(description = "KPIs over the tenant + search scope; see SubscriberHubKpis for the exact scope rule.")
    private SubscriberHubKpis kpis;
    @Schema(description = "One page of rows matching tenant + search + statusFilter, ordered newest subscriber first.")
    private Page<SubscriberHubRow> rows;
    @Schema(description = "The query actually applied after normalization and tenant resolution.")
    private AppliedQuery query;

    @Data
    @Builder
    public static class AppliedQuery {
        private int page;
        @Schema(description = "Page size after clamping to 1..200.")
        private int size;
        @Schema(description = "Normalized status filter, null for all.", nullable = true,
                allowableValues = {"ACTIVE", "GRACE", "EXPIRED", "SUSPENDED"})
        private String statusFilter;
        @Schema(description = "Effective company. Non-SYSADMIN callers are pinned to their own company; null = all "
                + "companies (SYSADMIN only).", nullable = true)
        private String companyId;
        @Schema(description = "Trimmed search text, matched case-insensitively as a substring of name, username or phone.",
                nullable = true)
        private String search;
        @Schema(description = "Nairobi business date used for expiry/GRACE/new-this-week calculations.")
        private java.time.LocalDate businessDate;
        @Schema(description = "Always KPIS_IGNORE_STATUS_FILTER_AND_PAGINATION.")
        private String kpiScope;
    }
}
