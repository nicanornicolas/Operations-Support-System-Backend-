package com.ikonex.ibs_api.customer.hotspot.dto;

import lombok.Builder;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class HotspotSessionResponse {
    private UUID id;
    private String voucherCode;
    private String status;
    private LocalDateTime startedAt;
    private LocalDateTime expiresAt;
    private String message;
}
