package com.ikonex.ibs_api.security.jwt;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserPrincipal {
    private String username;
    private String role;
    private String stationId;
    private String companyId;
    private String companyScope;
    private UUID investorScope;
    private Long regionScope;
}
