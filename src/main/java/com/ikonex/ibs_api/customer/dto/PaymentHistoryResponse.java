package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class PaymentHistoryResponse {
    private UUID id;
    private String mpesaReceipt;
    private String phoneNumber;
    private BigDecimal amount;
    private String status;
    private LocalDateTime createdAt;
}