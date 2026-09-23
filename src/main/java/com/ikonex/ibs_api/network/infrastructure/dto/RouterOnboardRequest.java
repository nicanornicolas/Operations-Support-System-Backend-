package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RouterOnboardRequest {
    @NotNull(message = "Station ID is required")
    private Long stationIdxno;

    @NotBlank(message = "IP address is required")
    private String ipAddress;

    @NotNull(message = "Port is required")
    @Builder.Default
    private Integer port = 8728;

    @NotBlank(message = "Username is required")
    private String username;

    @NotBlank(message = "Password is required")
    private String password;

    /** Optional operator-supplied asset code (e.g. "RTR-BDK-MSA-001"). If omitted, the naming engine derives one. */
    private String routerName;

    /** Optional company code (e.g. "BDK", "BSM", "ADR"). Defaults to CMP-BDK-001 when absent. */
    private String companyCode;

    /** Optional explicit VPN IP. If omitted, vpn_ip mirrors ip_address. */
    private String vpnIp;

    /** Optional router role (CORE, DISTRIBUTION, PPPOE, HOTSPOT). Mapped to a clean label on persist. */
    private String routerRole;

    private Boolean pppoeEnabled;
    private Boolean hotspotEnabled;
    private Boolean monitoringEnabled;
}