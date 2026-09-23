package com.ikonex.ibs_api.paymentintegration.dto;

import lombok.Builder;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class TriggerPaymentResponse {

    private UUID id;
    private Long packageId;
    private String packageName;
    private String customerNumber;
    private String paymentmode;
    private Boolean issuccessfull;
    private LocalDateTime datecreated;
    private String voucherCode;
    private String checkoutRequestId;
    private String status;
    private java.math.BigDecimal amount;
    private String mpesaReceipt;
    private LocalDateTime updatedAt;
}
