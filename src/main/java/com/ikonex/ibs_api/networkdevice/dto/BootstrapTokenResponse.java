package com.ikonex.ibs_api.networkdevice.dto;

import java.time.LocalDateTime;

/**
 * {@code routerId} is the {@code network_device} id; {@code routerIdxno} the {@code network_routers} row.
 * {@code preflightCommand} changes nothing on the router: it prints what the provisioning command will
 * treat as the internet, which ports go downstream and which become customer ports.
 */
public record BootstrapTokenResponse(Long routerId, String identity, String allocatedVpnIp,
                                     String fetchCommand, LocalDateTime expiresAt, String status,
                                     Long routerIdxno, String preflightCommand) {}
