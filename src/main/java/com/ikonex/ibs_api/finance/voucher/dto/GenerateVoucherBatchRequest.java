package com.ikonex.ibs_api.finance.voucher.dto;

import lombok.Data;

@Data
public class GenerateVoucherBatchRequest {

    private Long packageId;

    /** 1..500 clamped. */
    private Integer quantity;

    private String codePrefix;

    /** 4..12, default 8. */
    private Integer codeLength;

    /** CASH | BANK_TRANSFER */
    private String channel;

    private String stationId;

    /**
     * Optional. Only meaningful for SYSADMIN without a selected tenant context;
     * every other role is locked to its JWT company (a different value is 403).
     */
    private String companyId;
}