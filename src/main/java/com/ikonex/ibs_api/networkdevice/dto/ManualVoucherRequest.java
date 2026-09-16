package com.ikonex.ibs_api.networkdevice.dto;

import lombok.Data;

@Data
public class ManualVoucherRequest {

    private Long packageId;
    private Integer count;
    private String stationId;
    private String companyId;
    private String voucherType;
}
