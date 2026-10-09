package com.ikonex.ibs_api.customer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImportClientRowDto {
    private long rowNumber;
    private String username;
    /** Old system's login password, if the export carries one. Never logged. */
    @ToString.Exclude
    private String password;
    private String firstName;
    private String lastName;
    private String email;
    private String phone;
    private String accountNumber;
    private String connection;
    private Boolean active;
    private String packageName;
    private String nas;
    private LocalDateTime lastOnline;
    private LocalDateTime expiry;
    /** Warnings found while reading the row; reported only if the row is imported. */
    @lombok.Builder.Default
    @ToString.Exclude
    private java.util.List<String> notes = new java.util.ArrayList<>();
}
