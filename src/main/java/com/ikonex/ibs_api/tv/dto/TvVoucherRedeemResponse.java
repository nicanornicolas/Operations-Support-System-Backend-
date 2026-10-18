package com.ikonex.ibs_api.tv.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TvVoucherRedeemResponse {

    private String voucherCode;
    private String macAddress;
    private String packageName;

    @Schema(description = "True when the TV already had time and the voucher was added on top of it.")
    private boolean extended;

    @Schema(description = "True when this voucher had already been redeemed for this same TV; nothing was added.")
    private boolean alreadyRedeemed;

    @Schema(description = "When the TV's internet access now ends.")
    private Instant tvAccessExpiresAt;
}
