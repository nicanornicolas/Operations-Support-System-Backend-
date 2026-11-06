package com.ikonex.ibs_api.networkdevice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** "Already paid?" from the captive portal: the paying phone number and the M-Pesa code prove the purchase. */
@Data
@Schema(description = """
        Gets a paid hotspot package back on the device in front of the portal, for a customer whose phone \
        is no longer signed in (its private Wi-Fi address changed, or the sign-in cookie was lost). The \
        package moves to this device: one device per purchase.""")
public class ReconnectByReceiptRequest {

    @Schema(description = "The phone number that paid, any Kenyan form.", example = "0712345678")
    private String phone;

    @Schema(description = "The M-Pesa confirmation code from the payment SMS.", example = "UK3PC0ENZQ")
    private String mpesaCode;

    @Schema(description = "The device's MAC from the router redirect; recovered from the router when missing.")
    private String macAddress;

    @Schema(description = "The device's hotspot address from the router redirect.")
    private String clientIp;
}
