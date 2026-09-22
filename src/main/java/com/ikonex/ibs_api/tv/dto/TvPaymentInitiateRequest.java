package com.ikonex.ibs_api.tv.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class TvPaymentInitiateRequest {
    private Long customerId;
    @NotBlank
    private String phone;
    @NotBlank
    private String macAddress;
    @NotNull
    private Long packageId;
    @NotNull
    private BigDecimal submittedAmount;
}
