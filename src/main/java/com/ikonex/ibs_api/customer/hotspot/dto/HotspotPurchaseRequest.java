package com.ikonex.ibs_api.customer.hotspot.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import java.util.UUID;

@Data
public class HotspotPurchaseRequest {
    @NotNull(message = "Package ID is required")
    private UUID packageId;

    @NotBlank(message = "Phone number is required")
    private String phoneNumber;
}
