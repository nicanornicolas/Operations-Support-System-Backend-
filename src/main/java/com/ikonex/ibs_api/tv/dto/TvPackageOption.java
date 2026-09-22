package com.ikonex.ibs_api.tv.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class TvPackageOption {
    private Long packageId;
    private String name;
    private String validityLabel;
    private String speedLabel;
    private BigDecimal price;
    private Boolean availableForDevice;
    private String notes;
}
