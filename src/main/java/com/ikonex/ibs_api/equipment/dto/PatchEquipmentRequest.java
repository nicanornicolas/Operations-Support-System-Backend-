package com.ikonex.ibs_api.equipment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@Schema(description = "Patch equipment asset request")
public class PatchEquipmentRequest {
    private String type;
    private String model;
    private String serialNumber;
    private BigDecimal costPrice;
    private BigDecimal paidSoFar;
    private String status;
    private LocalDate acquiredAt;
    private String companyId;
    private String stationId;
    private Long assignedToUserIdxno;
    private Long linkedNetworkDeviceId;
    private Long linkedNetworkRouterIdxno;
    private Long linkedCustomerDeviceId;
}
