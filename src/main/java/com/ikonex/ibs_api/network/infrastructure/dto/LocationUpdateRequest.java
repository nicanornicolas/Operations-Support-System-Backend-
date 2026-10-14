package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Rename a location or move its pin. Its region and company stay. */
@Getter
@Setter
@NoArgsConstructor
public class LocationUpdateRequest {
    @NotBlank(message = "Location name is required")
    @Size(max = 150)
    private String name;
    private BigDecimal latitude;
    private BigDecimal longitude;
}
