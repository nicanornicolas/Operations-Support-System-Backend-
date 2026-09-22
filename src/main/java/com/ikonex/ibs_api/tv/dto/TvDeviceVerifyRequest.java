package com.ikonex.ibs_api.tv.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class TvDeviceVerifyRequest {
    @NotBlank
    private String customerPhone;
    @NotBlank
    private String macAddress;
    private String postalAddress;
    private Long selectedPackageId;
}
