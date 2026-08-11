package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SubscriberProvisioningRequest {
    @NotNull(message = "Station ID is required")
    private Long stationIdxno;

    @NotBlank(message = "PPPoE username is required")
    private String pppoeUsername;

    @NotBlank(message = "PPPoE password is required")
    private String pppoePassword;
}