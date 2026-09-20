package com.ikonex.ibs_api.authentication.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class AccountTypeRequest {
    private String username;
    private String password;
}
