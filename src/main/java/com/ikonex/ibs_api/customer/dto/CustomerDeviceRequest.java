package com.ikonex.ibs_api.customer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class CustomerDeviceRequest {

    @NotNull(message = "Customer is required")
    private Long customerIdxno;

    @NotBlank(message = "MAC address is required")
    @Pattern(
            regexp = "(?i)^([0-9a-f]{2}:){5}[0-9a-f]{2}$",
            message = "MAC address must use XX:XX:XX:XX:XX:XX format"
    )
    private String macAddress;

    @NotBlank(message = "Device name is required")
    private String deviceName;
}
