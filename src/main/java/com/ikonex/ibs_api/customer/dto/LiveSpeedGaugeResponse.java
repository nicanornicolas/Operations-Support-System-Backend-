package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
public class LiveSpeedGaugeResponse {
    private boolean online;
    private String interfaceName;
    private BigDecimal downloadMbps;
    private BigDecimal uploadMbps;
    private Long downloadBps;
    private Long uploadBps;
    private String routerName;
    private LocalDateTime sampledAt;
}