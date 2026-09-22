package com.ikonex.ibs_api.session.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;
import org.springframework.data.domain.Page;

@Data
@Builder
@Schema(description = "Paginated live session response with aggregate KPIs.")
public class LiveSessionListResponse {
    @Schema(description = "Aggregate counters across the filtered live session set.")
    private LiveSessionKpisDTO kpis;
    @Schema(description = "Paginated live session rows.")
    private Page<LiveSessionDTO> sessions;
}
