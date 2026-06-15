package com.ikonex.ibs_api.customer.hotspot.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class VoucherAuthRequest {
    @NotBlank(message = "Voucher code is required")
    private String code;
    
    private String macAddress;
    private String ipAddress;
    private Long deviceId;
}
