package com.ikonex.ibs_api.customer.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

@Data
public class CustomerRequest {

    @NotBlank(message = "Username is required")
    @Size(min = 3, max = 50)
    private String username;

    @NotBlank(message = "Password is required")
    @Size(min = 8, message = "Password must be at least 8 characters")
    private String password;

    @NotBlank(message = "First name is required")
    private String firstname;

    @NotBlank(message = "Last name is required")
    private String lname;

    @Email(message = "Invalid email format")
    private String email;

    @Pattern(regexp = "^\\+?[0-9]{7,15}$", message = "Invalid phone number")
    private String phoneNumber;

    private String acno;
    private String accesspoint;

    @NotBlank(message = "IP address is required")
    private String ip;

    @NotBlank(message = "Package is required")
    private String packageName;

    @NotBlank(message = "Customer type is required")
    private String custtype;

    @NotBlank(message = "Role is required")
    private String role;

    private String roleId;
    private Boolean isActive = true;
    private Boolean isSubActive = true;
    private Boolean canLogin = true;
}