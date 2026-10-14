package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Rename a region. The region code stays: other records refer to it. */
@Getter
@Setter
@NoArgsConstructor
public class RegionUpdateRequest {
    @NotBlank(message = "Region name is required")
    @Size(max = 150)
    private String name;
    @Size(max = 255)
    private String description;
}
