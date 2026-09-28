package com.ikonex.ibs_api.finance.voucher.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One row of the finance voucher-batch ledger (BACKEND_API_CONCERNS #12).
 * Money is a KES decimal string at scale 2; timestamps are UTC instants.
 */
@Data
@Builder
@Schema(description = "Finance voucher batch ledger row. Money: KES decimal strings. Timestamps: UTC instants.")
public class VoucherBatchResponse {

    @Schema(description = "Stable identifier of the ledger row (UUID). Use this for GET /{id}.")
    private UUID batchId;

    @Schema(description = "Display label VB-{company}-{yyyy}-{6 digits}. Unique, but a label: do not parse it.")
    private String batchNumber;

    @Schema(description = "Stable link to the minted vouchers: equals voucherBatchId on every hotspot voucher of "
            + "this batch (filter GET /api/v1/hotspot/vouchers/export/print?voucherBatchId=...). "
            + "Null for batches minted before the linkage existed.")
    private String sessionBatchId;

    private String companyId;

    private String stationId;

    private Long packageId;

    @Schema(description = "Package name snapshotted at mint time.")
    private String packageName;

    private Integer quantity;

    @DecimalString
    @Schema(description = "KES, scale 2, snapshotted from net_packages.price at mint time.", type = "string", example = "50.00")
    private BigDecimal unitPrice;

    @DecimalString
    @Schema(description = "KES, scale 2 = unitPrice * quantity. Posted to GL at sale (Dr 1130 cash / 1120 bank, Cr 4100).",
            type = "string", example = "5000.00")
    private BigDecimal totalValue;

    @Schema(description = "CASH | BANK_TRANSFER")
    private String channel;

    @Schema(description = "ACTIVE")
    private String status;

    private String codePrefix;

    private Integer codeLength;

    private String createdByUsername;

    @Schema(description = "Instant (UTC).")
    private Instant createdAt;

    @Schema(description = "Voucher rows found for sessionBatchId; null when the batch has no linkage.")
    private Long mintedCount;

    @Schema(description = "Of mintedCount, rows with redeemedAt set; null when the batch has no linkage.")
    private Long redeemedCount;

    @Schema(description = "Voucher codes: only on the POST response (and its idempotent replay); null in list/detail.")
    private List<String> codes;
}
