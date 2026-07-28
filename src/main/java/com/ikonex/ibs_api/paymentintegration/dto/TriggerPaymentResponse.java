package com.ikonex.ibs_api.paymentintegration.dto;

import lombok.Builder;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Builder
public class TriggerPaymentResponse {

    private Integer idxno;
    private Long packageId;
    private String packageName;
    private String customerNumber;
    private String paymentmode;
    private Boolean issuccessfull;
    private LocalDateTime datecreated;
    private String voucherCode;
    private String checkoutRequestId;
    private String status;
}
