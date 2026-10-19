package com.ikonex.ibs_api.tv.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = """
        Redeem a TV voucher for a TV. With X-TV-Portal-Token (the TV portal) the TV's MAC, the customer \
        phone and the router come from the token; macAddress and customerPhone may be left out and, if \
        sent, must match it. Staff (bearer JWT) send macAddress and customerPhone.""")
public class TvVoucherRedeemRequest {

    @NotBlank
    @Schema(description = "Voucher code as printed; case and surrounding spaces are ignored.", example = "TV7K2M9Q")
    private String voucherCode;

    @Schema(description = "TV MAC. Required for staff; portal callers may leave it out.", example = "AA:BB:CC:DD:EE:FF")
    private String macAddress;

    @Schema(description = "Customer (owner) phone. Required for staff; portal callers may leave it out.", example = "0712345678")
    private String customerPhone;
}
