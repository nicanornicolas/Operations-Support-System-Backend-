package com.ikonex.ibs_api.systemsetup.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Request object for updating a system user's profile details")
public class UpdateSystemUserRequest {

    @NotBlank(message = "Username is required")
    @Size(min = 3, max = 50, message = "Username must be between 3 and 50 characters")
    @Schema(description = "Unique username for the system user", example = "john_doe")
    private String username;

    @NotBlank(message = "First name is required")
    @Schema(description = "User's first name", example = "John")
    private String fname;

    @Schema(description = "User's middle name", example = "M")
    private String middleName;

    @Schema(description = "User's other name (last name)", example = "Doe")
    private String otherName;

    @Email(message = "Invalid email format")
    @Schema(description = "Unique email address", example = "john.doe@example.com")
    private String email;

    @Pattern(
        regexp = "^\\+?[0-9]{7,15}$", message = "Invalid phone number format"
    )
    @Schema(description = "Unique phone number", example = "+254712345678")
    private String phoneNumber;

    @Schema(description = "Flag indicating if the user is active", example = "true")
    private Boolean isactive;

    @Schema(description = "Flag indicating if the user has login privileges", example = "true")
    private Boolean canLogin;

    @Schema(description = "Station ID for multi-tenant isolation", example = "station-01")
    private String stationId;

    @Schema(description = "Company ID for multi-tenant isolation", example = "company-01")
    private String companyId;
}
