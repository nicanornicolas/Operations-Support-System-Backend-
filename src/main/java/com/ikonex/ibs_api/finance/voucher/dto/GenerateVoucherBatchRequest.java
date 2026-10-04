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

    /**
     * Optional. Unit price (KES) the operator saw; a different server price is
     * 409 PACKAGE_CHANGED with data.serverUnitPrice.
     */
    private java.math.BigDecimal expectedUnitPrice;

    /**
     * Set true to mint a batch identical (company, package, quantity, unit price,
     * operator) to one minted in the last 60 s without an Idempotency-Key;
     * otherwise that case is 409 POSSIBLE_DUPLICATE_BATCH.
     */
    private Boolean confirmDuplicate;

    /** Router (network_device.id) the batch is minted for; its vouchers work only there. */
    private Long deviceId;
}