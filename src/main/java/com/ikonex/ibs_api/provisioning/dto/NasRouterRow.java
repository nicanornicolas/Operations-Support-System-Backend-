package com.ikonex.ibs_api.provisioning.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "NAS router row with topology ids and latest telemetry")
public class NasRouterRow {
    private Long routerId;
    private Long deviceId;
    private String name;
    private String model;
    private String serialNumber;
    private String status;
    private Boolean online;
    private String managementIp;
    private String winboxTunnelAddress;
    private Integer winboxTunnelPort;
    private Integer activeSessions;
    private Integer cpuUsage;
    private Long freeMemory;
    private Long totalMemory;
    private String uptime;
    private LocalDateTime snapshotAt;
    private String companyCode;
    private String stationName;
}
