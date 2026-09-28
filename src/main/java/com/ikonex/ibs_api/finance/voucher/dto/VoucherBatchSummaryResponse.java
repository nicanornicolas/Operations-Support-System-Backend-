package com.ikonex.ibs_api.finance.voucher.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/** Batch-ledger KPIs: ACTIVE batches in the caller's company scope. */
@Data
@Builder
@Schema(description = "Voucher batch ledger totals over ACTIVE batches in the caller's company scope.")
public class VoucherBatchSummaryResponse {

    @Schema(description = "Effective company scope; null = all tenants (SYSADMIN without a tenant only).")
    private String companyId;

    private long batches;

    @Schema(description = "Sum of quantity over those batches.")
    private long vouchers;

    @DecimalString
    @Schema(description = "KES, scale 2: sum of totalValue (what was posted to GL at sale).", type = "string", example = "12500.00")
    private BigDecimal totalValue;
}
