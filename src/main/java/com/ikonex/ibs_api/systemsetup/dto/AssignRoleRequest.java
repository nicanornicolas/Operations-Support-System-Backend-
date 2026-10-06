package com.ikonex.ibs_api.systemsetup.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Request object for assigning a role to a user")
public class AssignRoleRequest {
    
    @NotBlank(message = "Role code is required")
    @Schema(description = "The code of the role to assign to the user", example = "02")
    @com.fasterxml.jackson.annotation.JsonAlias("role")
    private String roleCode;
}
