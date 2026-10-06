package com.ikonex.ibs_api.networkdevice.dto;

import java.time.LocalDateTime;

/**
 * Where a router is in zero-touch provisioning. {@code status} is PENDING (command issued),
 * DELIVERED (the router fetched the script), COMPLETED (the router ran it to the end),
 * EXPIRED or REVOKED. {@code online} is true once monitoring has reached the router over
 * the tunnel.
 */
public record ProvisioningStatusResponse(Long routerId, Long routerIdxno, String identity, String vpnIp,
                                         String status, LocalDateTime expiresAt, LocalDateTime deliveredAt,
                                         boolean online, boolean apiAuthenticated) {}
