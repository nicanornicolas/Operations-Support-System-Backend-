package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StationRequest {
    @NotNull(message = "Location ID is required")
    private Long locationIdxno;

    @NotBlank(message = "Station name is required")
    @Size(max = 150)
    private String name;

    private String powerType;
    private String backhaulType;
}