package com.ikonex.ibs_api.networkdevice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDate;

/**
 * Individual-voucher KPIs (BACKEND_API_CONCERNS #12). Every count is over the same
 * row set: vouchers in the caller's tenant scope, matching {@code source}, created
 * inside [from, to] (Africa/Nairobi calendar dates, inclusive).
 */
@Data
@Builder
@Schema(description = "Voucher KPIs. Scope = caller's tenant (+station), source filter, created_at window.")
public class HotspotVoucherStatsResponse {
    @Schema(description = "Voucher rows in the row set.")
    private long totalVoucherCodes;
    @Schema(description = "redeemed_at IS NOT NULL (activated at least once), any status.")
    private long usedCodes;
    @Schema(description = "redeemed_at IS NULL and status ACTIVE (still redeemable).")
    private long unusedCodes;
    @Schema(description = "redeemed_at IS NULL and status EXPIRED (shelf life ran out before use).")
    private long expiredUnusedCodes;
    @Schema(description = "Distinct voucherBatchId values in the row set.")
    private long batches;
    @Schema(description = "round(usedCodes * 100 / totalVoucherCodes); 0 when there are no vouchers.")
    private long redemptionRatePercent;
    @Schema(description = "MINTED (default: admin/finance minted) | PURCHASED (M-Pesa portal, HOT-*) | ALL")
    private String source;
    @Schema(description = "Effective company scope; null = all tenants (SYSADMIN without a tenant only).")
    private String companyId;
    @Schema(description = "Effective station scope; null = all stations in the company scope.")
    private String stationId;
    @Schema(description = "Date-only, Africa/Nairobi, inclusive. Null = unbounded.", type = "string", format = "date")
    private LocalDate from;
    @Schema(description = "Date-only, Africa/Nairobi, inclusive. Null = unbounded.", type = "string", format = "date")
    private LocalDate to;
}
