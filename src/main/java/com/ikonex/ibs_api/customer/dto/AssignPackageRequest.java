package com.ikonex.ibs_api.customer.dto;

import lombok.Data;
import java.util.UUID;

@Data
public class AssignPackageRequest {
    private UUID customerId;
    private UUID packageId;
    private UUID accountId;
}
