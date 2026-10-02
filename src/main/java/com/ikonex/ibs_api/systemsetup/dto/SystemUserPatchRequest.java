package com.ikonex.ibs_api.systemsetup.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import lombok.Data;

@Data
@Schema(description = "Partial update. Omitted or null fields are left unchanged.")
public class SystemUserPatchRequest {
    @Size(min = 3, max = 50) @Pattern(regexp = "^[A-Za-z0-9._@-]+$") private String username;
    @Pattern(regexp = ".*\\S.*") @Size(max = 50) private String fname;
    @Size(max = 50) private String middleName;
    @Size(max = 50) private String otherName;
    @Email @Size(max = 100) private String email;
    @Pattern(regexp = "^\\+?[0-9]{7,15}$") private String phoneNumber;
    @Pattern(regexp = ".*\\S.*") @Size(max = 20) private String role;
    @Size(max = 50) private String stationId;
    @Size(max = 50) private String companyId;
    private Boolean isactive;
    private Boolean canLogin;
}
