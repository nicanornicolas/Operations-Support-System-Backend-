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

    /** Router (network_device.id) the stock is minted for; locks redemption to it. */
    private Long deviceId;

    /** Optional code prefix; ambiguous characters (I, L, O, 0, 1) are stripped. Max 8. */
    private String prefix;

    /** Optional total code length, 4..12 (default 8 when a prefix is given). */
    private Integer codeLength;
}
