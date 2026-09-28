package com.ikonex.ibs_api.tv.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Schema(description = """
        TV pre-payment request. The canonical body (normalized phone, customerPhone, MAC, packageId, \
        submittedAmount at scale 2, customerId, tenant) is hashed and bound to the Idempotency-Key.""")
public class TvPaymentInitiateRequest {

    @Schema(description = """
            Staff JWT callers only: existing customers.idxno to credit. Must belong to the caller's tenant. \
            Ignored for portal-token callers (the customer is resolved from customerPhone).""")
    private Long customerId;

    @NotBlank
    @Schema(description = """
            M-Pesa payer phone (receives the STK prompt and the M-Pesa receipt SMS). Same accepted formats \
            as verification; normalized to 254XXXXXXXXX. May differ from customerPhone (someone else pays).""",
            example = "254712345678")
    private String phone;

    @Schema(description = """
            Account owner phone (owns the customer record and the TV entitlement). Defaults to phone. For \
            portal-token callers it must equal the phone the token binds, else 403 TV_PORTAL_TOKEN_MISMATCH.""",
            example = "254712345678")
    private String customerPhone;

    @NotBlank
    @Schema(description = "TV device MAC. Portal-token callers must send the MAC the token binds.", example = "AA:BB:CC:DD:EE:FF")
    private String macAddress;

    @NotNull
    @Schema(description = "TV package id from GET /api/v1/tv/packages/eligible.", example = "42")
    private Long packageId;

    @NotNull
    @Schema(type = "string", description = """
            Price the user saw (decimal string or number). Must equal the server price at scale 2, else \
            409 AMOUNT_MISMATCH with data.serverAmount.""", example = "1500.00")
    private BigDecimal submittedAmount;
}
