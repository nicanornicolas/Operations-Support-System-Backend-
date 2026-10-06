package com.ikonex.ibs_api.networkdevice.dto;

import java.time.LocalDateTime;

/** {@code routerId} is the {@code network_device} id; {@code routerIdxno} the {@code network_routers} row. */
public record BootstrapTokenResponse(Long routerId, String identity, String allocatedVpnIp,
                                     String fetchCommand, LocalDateTime expiresAt, String status,
                                     Long routerIdxno) {}
