package com.ikonex.ibs_api.analytics.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentAnalyticsSummary {
    private BigDecimal totalRevenue;
    private Long paymentCount;
    private BigDecimal averagePayment;
    private Long successfulPayments;
    private Long failedPayments;
}
