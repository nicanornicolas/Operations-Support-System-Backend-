package com.ikonex.ibs_api.paymentintegration.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class TriggerPaymentRequest {

    @NotNull(message = "Package ID is required")
    private Long packageId; 

    @NotBlank(message = "Customer number is required")
    private String customerNumber;

    @NotBlank(message = "Payment mode is required")
    private String paymentmode;
}