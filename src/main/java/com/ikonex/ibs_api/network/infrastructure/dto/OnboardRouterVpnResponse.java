package com.ikonex.ibs_api.network.infrastructure.dto;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OnboardRouterVpnResponse {
    private Long routerIdxno;
    private String routerName;
    private String vpnIp;
    private String wireguardPublicKey;
    private String ztpScript;
}