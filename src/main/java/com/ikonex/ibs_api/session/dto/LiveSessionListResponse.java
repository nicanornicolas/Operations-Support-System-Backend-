package com.ikonex.ibs_api.session.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;
import org.springframework.data.domain.Page;

import java.time.Instant;

@Data
@Builder
@Schema(description = "Paginated live session response with aggregate KPIs. The table is a paginated view "
        + "(page/size, size clamped to 1..200, default 50) ordered by connectedAt descending; "
        + "clients must page through sessions.totalPages to show every session. KPIs cover the whole scope.")
public class LiveSessionListResponse {
    @Schema(description = "Aggregate counters across the whole filtered scope, not the page.")
    private LiveSessionKpisDTO kpis;
    @Schema(description = "Paginated live session rows (content, totalElements, totalPages, number, size).")
    private Page<LiveSessionDTO> sessions;
    @Schema(description = "The scope actually applied, after tenant resolution and size clamping.")
    private Scope scope;
    @Schema(description = "When this snapshot was read, UTC instant. Data is read live on every call; there is no server cache.")
    private Instant generatedAt;
    @Schema(description = "Suggested polling interval in seconds. RADIUS interim updates arrive every few minutes, "
            + "so polling faster only re-reads the same counters.", example = "30")
    private int refreshIntervalSeconds;

    @Data
    @Builder
    @Schema(description = "Applied query scope.")
    public static class Scope {
        @Schema(description = "Effective company code. Non-SYSADMIN callers are always pinned to their own company; "
                + "null means all companies (SYSADMIN only).", nullable = true)
        private String companyId;
        @Schema(description = "Effective station filter, null for all stations.", nullable = true)
        private String stationId;
        @Schema(description = "Zero-based page number applied.")
        private int page;
        @Schema(description = "Page size applied after clamping.")
        private int size;
    }
}
