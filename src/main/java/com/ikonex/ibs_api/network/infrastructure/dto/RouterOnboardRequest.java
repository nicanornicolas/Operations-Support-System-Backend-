package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RouterOnboardRequest {
    @NotNull(message = "Station ID is required")
    private Long stationIdxno;

    @NotBlank(message = "IP address is required")
    private String ipAddress;

    @NotNull(message = "Port is required")
    @Builder.Default
    private Integer port = 8728;

    @NotBlank(message = "Username is required")
    private String username;

    @NotBlank(message = "Password is required")
    private String password;
}