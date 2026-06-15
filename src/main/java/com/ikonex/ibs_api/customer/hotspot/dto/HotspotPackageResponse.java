package com.ikonex.ibs_api.customer.hotspot.dto;

import lombok.Builder;
import lombok.Data;
import java.math.BigDecimal;
import java.util.UUID;

@Data
@Builder
public class HotspotPackageResponse {
    private UUID id;
    private String name;
    private BigDecimal price;
    private Integer duration; // hours
    private String description;
    private Integer noOfUsers;
}
