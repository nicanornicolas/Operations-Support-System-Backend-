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
}