package com.ikonex.ibs_api.finance.coa.dto;

import lombok.Builder;
import lombok.Getter;
import java.util.UUID;

@Getter
@Builder
public class FinancialDimensions {
    private final String companyId;
    private final Long regionId;
    private final Long locationId;
    private final Long stationId;
    private final Long routerId;
    private final UUID investorId;
    private final UUID investorAgreementId;
    private final String serviceType;
    private final Long packageId;
    private final UUID pppoePackageId;
    private final Long customerId;
    private final UUID transactionId;
}
