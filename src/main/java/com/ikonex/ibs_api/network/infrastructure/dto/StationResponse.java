package com.ikonex.ibs_api.network.infrastructure.dto;

import lombok.*;
import java.time.ZonedDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StationResponse {
    private Long idxno;
    private Long locationIdxno;
    private String locationName;
    private String companyId;
    private String name;
    private String powerType;
    private String backhaulType;
    private Boolean isActive;
    private ZonedDateTime createdAt;
}