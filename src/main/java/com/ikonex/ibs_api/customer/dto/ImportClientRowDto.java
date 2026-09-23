package com.ikonex.ibs_api.customer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImportClientRowDto {
    private long rowNumber;
    private String username;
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
}
