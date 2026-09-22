package com.ikonex.ibs_api.equipment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@Schema(description = "Create equipment asset request")
public class CreateEquipmentRequest {
    @NotBlank
    private String assetTag;
    @NotBlank
    private String type;
    private String model;
    @NotBlank
    private String serialNumber;
    private BigDecimal costPrice;
    private BigDecimal paidSoFar;
    @NotBlank
    private String status;
    private LocalDate acquiredAt;
    private String companyId;
    private String stationId;
    private Long assignedToUserIdxno;
    private Long linkedNetworkDeviceId;
    private Long linkedNetworkRouterIdxno;
    private Long linkedCustomerDeviceId;
}
