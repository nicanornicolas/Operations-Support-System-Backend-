package com.ikonex.ibs_api.finance.coa.repository;

import java.math.BigDecimal;

public interface AccountPostingSummary {
    String getAccountCode();
    BigDecimal getTotalAmount();
}
