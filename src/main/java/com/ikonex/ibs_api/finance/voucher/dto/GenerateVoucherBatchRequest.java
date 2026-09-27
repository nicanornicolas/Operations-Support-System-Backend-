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

    /** Router (network_device.id) the batch is minted for; its vouchers work only there. */
    private Long deviceId;
}