package com.ikonex.ibs_api.network.ipam.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IpMappingResponse {
    private String ipAddress;
    private String macAddress;
    private String username;
    private String serviceType;
    private String stationName;
    private String routerName;
    private String status;
    private LocalDateTime lastSeen;

    // Identity chain: RADIUS row -> hotspot session / PPPoE account -> payment -> router.
    /** Payer phone (hotspot) or customer phone (PPPoE). */
    private String subscriberPhone;
    private String subscriberName;
    private String voucher;
    private String mpesaReceipt;
    private String packageName;
    private LocalDateTime expiresAt;
    /** hotspot_session.id — target of the hotspot disconnect action. */
    private Long sessionId;
    private String companyId;
    private String nasIp;
    /** Upload from the subscriber (RADIUS Acct-Input), 64-bit. */
    private Long bytesIn;
    /** Download to the subscriber (RADIUS Acct-Output), 64-bit. */
    private Long bytesOut;
}
