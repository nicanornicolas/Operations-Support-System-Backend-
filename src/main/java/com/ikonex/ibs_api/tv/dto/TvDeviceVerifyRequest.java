package com.ikonex.ibs_api.tv.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = """
        TV device verification. Public endpoint (captive portal). The tenant is resolved from the \
        router serving the portal (routerIdentity, else clientIp subnet), then the caller's JWT, then \
        the portal-declared companyId; if none resolves the call fails closed with 503 TV_TENANT_UNRESOLVED. \
        A companyId that contradicts the serving router is rejected with 400 TV_TENANT_MISMATCH.""")
public class TvDeviceVerifyRequest {

    @NotBlank
    @Schema(description = """
            Customer (account owner) phone. Accepted: 07XXXXXXXX, 01XXXXXXXX, 2547XXXXXXXX, 2541XXXXXXXX, \
            +254..., with optional spaces, dashes, dots or parentheses. Normalized to 254XXXXXXXXX. \
            This phone owns the TV entitlement and the customer record; it is bound into the portal token.""",
            example = "0712 345 678")
    private String customerPhone;

    @NotBlank
    @Schema(description = "TV device MAC; any of AA:BB:CC:DD:EE:FF, AA-BB-..., AABB.CCDD.EEFF. Normalized to upper-case colon form.",
            example = "AA:BB:CC:DD:EE:FF")
    private String macAddress;

    @Schema(description = "Optional postal address (informational, not stored by verification).")
    private String postalAddress;

    @Schema(description = "Optional package the user already picked; adds PACKAGE_* soft warnings if it is not purchasable.")
    private Long selectedPackageId;

    @Schema(description = "RouterOS identity of the router serving the portal (preferred tenant source).", example = "IBS-HQ-HOTSPOT")
    private String routerIdentity;

    @Schema(description = "Client IP on the hotspot LAN, used to find the serving router by subnet.", example = "10.5.50.23")
    private String clientIp;

    @Schema(description = "Portal-declared company code. Used only when neither the router nor a JWT gives a tenant.", example = "IBS")
    private String companyId;
}
