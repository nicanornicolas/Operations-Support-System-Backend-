package com.ikonex.ibs_api.domain.company.dto;

import lombok.Builder;
import lombok.Getter;

import java.util.UUID;

@Getter
@Builder
public class CompanyResponse {
    private final UUID id;
    private final String code;
    private final String name;
    private final String alias;
    private final Boolean isActive;
    private final String subdomain;
    private final String customDomain;
    private final Boolean customDomainVerified;
    private final String primaryColor;
    private final String secondaryColor;
    private final String logoUrl;
    private final String supportPhone;
    private final String supportEmail;
}