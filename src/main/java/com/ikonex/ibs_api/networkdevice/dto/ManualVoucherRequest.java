package com.ikonex.ibs_api.networkdevice.dto;

import lombok.Data;

@Data
public class ManualVoucherRequest {

    private Long packageId;
    private Integer count;
    private String stationId;
    private String companyId;
    private String voucherType;

    /**
     * Optional. The unit price (KES) the operator saw when choosing the package.
     * If the server price differs: 409 PACKAGE_CHANGED with data.serverUnitPrice.
     */
    private java.math.BigDecimal expectedUnitPrice;
}
