package com.ikonex.ibs_api.tv.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = """
        TV device verification. Public endpoint (captive portal). For anonymous callers the tenant is \
        resolved only from the router serving the server-derived client IP; routerIdentity and companyId \
        are cross-checks (400 TV_TENANT_MISMATCH on contradiction) and never choose the tenant; no router \
        match fails closed with 503 TV_TENANT_UNRESOLVED. clientIp in the body never chooses the router; \
        it is only checked against a signed portal router (rid/sig).""")
public class TvDeviceVerifyRequest {

    @NotBlank
    @Schema(description = """
            Customer (account owner) phone. Accepted: 07XXXXXXXX, 01XXXXXXXX, 2547XXXXXXXX, 2541XXXXXXXX, \
            +254..., with optional spaces, dashes, dots or parentheses. Normalized to 254XXXXXXXXX. \
            This phone owns the TV entitlement and the customer record; it is bound into the portal token.""",
            example = "0712 345 678")
    private String customerPhone;

    @Schema(description = """
            TV device MAC; any of AA:BB:CC:DD:EE:FF, AA-BB-..., AABB.CCDD.EEFF. Normalized to upper-case colon form. \
            Required unless deviceToken is sent.""",
            example = "AA:BB:CC:DD:EE:FF")
    private String macAddress;

    @Schema(description = """
            Token of a device picked from GET /api/v1/tv/devices/nearby. Takes the place of macAddress; \
            422 TV_DEVICE_TOKEN_INVALID when expired or issued by another router.""")
    private String deviceToken;

    @Schema(description = "Optional postal address (informational, not stored by verification).")
    private String postalAddress;

    @Schema(description = "Optional package the user already picked; adds PACKAGE_* soft warnings if it is not purchasable.")
    private Long selectedPackageId;

    @Schema(description = "RouterOS identity of the router serving the portal (preferred tenant source).", example = "IBS-HQ-HOTSPOT")
    private String routerIdentity;

    @Schema(description = """
            The device's hotspot address from the router redirect. Never chooses the router; with a signed \
            portal router it is checked against that router's hotspot network (the address the server sees is \
            the site's public address).""")
    private String clientIp;

    @Schema(description = "Portal-declared company code: cross-check only (mismatch = 400). SYSADMIN JWT callers may use it to pick the company.", example = "IBS")
    private String companyId;
}
