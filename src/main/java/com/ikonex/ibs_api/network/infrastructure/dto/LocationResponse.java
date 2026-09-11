package com.ikonex.ibs_api.network.infrastructure.dto;

import lombok.*;
import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LocationResponse {
    private Long idxno;
    private Long regionIdxno;
    private String regionName;
    private String name;
    private String companyId;
    private BigDecimal latitude;
    private BigDecimal longitude;
    private Boolean isActive;
    private ZonedDateTime createdAt;
    private List<StationResponse> stations;
}