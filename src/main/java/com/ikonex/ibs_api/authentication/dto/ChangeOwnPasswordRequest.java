package com.ikonex.ibs_api.authentication.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ChangeOwnPasswordRequest {
    @NotBlank private String currentPassword;
    @NotBlank @Size(min = 12, max = 128) private String newPassword;
}
