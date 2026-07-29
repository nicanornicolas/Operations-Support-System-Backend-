package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RegionRequest {
    @NotBlank(message = "Region code is required")
    @Size(max = 50)
    private String regionCode;

    @NotBlank(message = "Region name is required")
    @Size(max = 150)
    private String name;

    @Size(max = 255)
    private String description;
}