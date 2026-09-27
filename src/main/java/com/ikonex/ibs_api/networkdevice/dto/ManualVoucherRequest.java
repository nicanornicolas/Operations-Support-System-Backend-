package com.ikonex.ibs_api.networkdevice.dto;

import lombok.Data;

@Data
public class ManualVoucherRequest {

    private Long packageId;
    private Integer count;
    private String stationId;
    private String companyId;
    private String voucherType;

    /** Optional code prefix; ambiguous characters (I, L, O, 0, 1) are stripped. Max 8. */
    private String prefix;

    /** Optional total code length, 4..12 (default 8 when a prefix is given). */
    private Integer codeLength;
}
