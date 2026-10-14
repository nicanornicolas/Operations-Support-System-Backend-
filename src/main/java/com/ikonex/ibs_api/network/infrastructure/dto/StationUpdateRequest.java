package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Rename a station or correct its power and backhaul. Its location stays. */
@Getter
@Setter
@NoArgsConstructor
public class StationUpdateRequest {
    @NotBlank(message = "Station name is required")
    @Size(max = 150)
    private String name;
    private String powerType;
    private String backhaulType;
}
