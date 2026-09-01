package com.ikonex.ibs_api.networkdevice.dto;

import java.time.LocalDateTime;

public record BootstrapTokenResponse(Long routerId, String identity, String allocatedVpnIp,
                                     String fetchCommand, LocalDateTime expiresAt, String status) {}
