package com.ikonex.ibs_api.authentication.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

@Data
public class RegisterRequest {

    @NotBlank(message = "Username is required")
    @Size(min = 3, max = 50, message = "Username must be between 3 and 50 characters")
    private String username;

    @NotBlank(message = "Password is required")
    @Size(min = 8, message = "Password must be at least 8 characters")
    private String password;

    @NotBlank(message = "Role is required")
    @com.ikonex.ibs_api.systemsetup.validation.RoleCode
    private String role;

    @NotBlank(message = "First name is required")
    private String fname;

    private String middleName;
    private String otherName;

    @Email(message = "Invalid email format")
    private String email;

    @Pattern(
        regexp = "^\\+?[0-9]{7,15}$",message = "Invalid phone number format"
    )
    private String phoneNumber;

    private String stationId;
    private String companyId;

    /** Investor party id; SYSADMIN-only, required when the role is INVESTOR. */
    private java.util.UUID investorId;
}
