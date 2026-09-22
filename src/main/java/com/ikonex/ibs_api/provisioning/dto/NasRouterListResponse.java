package com.ikonex.ibs_api.provisioning.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Unified NAS router list response")
public class NasRouterListResponse {
    private NasRouterKpis kpis;
    private List<NasRouterRow> rows;
}
