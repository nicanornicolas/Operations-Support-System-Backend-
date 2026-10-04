package com.ikonex.ibs_api.systemsetup.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import lombok.Data;

@Data
@Schema(description = "New system user. Password is write-only and never returned.")
public class CreateSystemUserRequest {
    @NotBlank @Size(min = 3, max = 50) @Pattern(regexp = "^[A-Za-z0-9._@-]+$")
    @Schema(example = "jane.doe") private String username;
    @NotBlank @Size(min = 12, max = 128) @Schema(example = "ChangeMe123!secure") private String password;
    @NotBlank @Size(max = 50) @Schema(example = "Jane") private String fname;
    @Size(max = 50) private String middleName;
    @Size(max = 50) private String otherName;
    @Email @Size(max = 100) private String email;
    @Pattern(regexp = "^\\+?[0-9]{7,15}$") private String phoneNumber;
    @NotBlank @Size(max = 20) @com.ikonex.ibs_api.systemsetup.validation.RoleCode private String role;
    @Size(max = 50) private String stationId;
    @Size(max = 50) private String companyId;
    @Schema(description = "Investor party id (SYSADMIN only, required when role is INVESTOR)")
    private java.util.UUID investorId;
    private Boolean isactive;
    private Boolean canLogin;
}
