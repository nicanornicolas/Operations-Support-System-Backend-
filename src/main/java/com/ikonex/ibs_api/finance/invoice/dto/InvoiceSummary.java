package com.ikonex.ibs_api.finance.invoice.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class InvoiceSummary {

    private long allInvoicesCount;

    private long pendingCount;

    private long overdueCount;

    private BigDecimal pendingAmount;

    private BigDecimal collectedAmount;

    private long paidCount;
}