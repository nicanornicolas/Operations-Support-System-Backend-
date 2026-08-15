package com.ikonex.ibs_api.finance.reports.dto;

import java.math.BigDecimal;

public record ReportLineItem(String accountCode, String accountName, BigDecimal amount) {
}
