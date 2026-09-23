package com.ikonex.ibs_api.equipment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Equipment asset row")
public class AssetItemResponse {
    private Long id;
    private String name;
    private String type;
    private String model;
    private String serialNumber;
    private String status;
    private BigDecimal costPrice;
    private BigDecimal paidSoFar;
    private LocalDateTime createdAt;
    private String assignedSubscriberName;
    private Boolean returned;
    private Boolean damaged;
    private Boolean sold;
}
