package com.ikonex.ibs_api.customer.hotspot.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class PaymentStatusResponse {
    private Integer paymentId;
    private boolean paid;
    private String voucherCode;
    private String message;
}
