package com.ikonex.ibs_api.systemsetup.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "New password set by an administrator. Write-only, never returned.")
public class AdminPasswordResetRequest {
    @NotBlank @Size(min = 12, max = 128) private String newPassword;
}
