package com.ikonex.ibs_api.network.infrastructure.dto;

import lombok.*;
import java.time.ZonedDateTime;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RegionResponse {
    private Long idxno;
    private String regionCode;
    private String name;
    private String description;
    private Boolean isActive;
    private ZonedDateTime createdAt;
    private List<LocationResponse> locations;
}