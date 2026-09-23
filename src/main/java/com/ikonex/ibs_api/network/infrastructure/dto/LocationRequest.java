package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;
import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LocationRequest {
    @NotNull(message = "Region ID is required")
    private Long regionIdxno;

    @NotBlank(message = "Location name is required")
    @Size(max = 150)
    private String name;

    private BigDecimal latitude;
    private BigDecimal longitude;
}