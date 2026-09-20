package com.ikonex.ibs_api.domain.company.dto;

import lombok.Data;

@Data
public class UpdateCompanyBrandingRequest {
    private String primaryColor;
    private String secondaryColor;
    private String logoUrl;
    private String supportPhone;
    private String supportEmail;
    private String subdomain;
    private String customDomain;
}
