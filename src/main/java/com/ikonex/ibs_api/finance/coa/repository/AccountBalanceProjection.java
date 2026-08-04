package com.ikonex.ibs_api.finance.coa.repository;

import java.math.BigDecimal;

public interface AccountBalanceProjection {
    String getAccountCode();
    BigDecimal getBalance();
    Long getPostingCount();
}
