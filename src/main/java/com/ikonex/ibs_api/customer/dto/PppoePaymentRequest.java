package com.ikonex.ibs_api.customer.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.UUID;

@Data
public class PppoePaymentRequest {
    private UUID customerId;
    private String phoneNumber;
    private BigDecimal amount;
    private UUID accountId;
    private UUID subscriptionId;
}
