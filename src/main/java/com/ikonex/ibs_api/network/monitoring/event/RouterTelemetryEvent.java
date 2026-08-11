package com.ikonex.ibs_api.network.monitoring.event;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@AllArgsConstructor
public class RouterTelemetryEvent {
    private Long routerId;
    private String routerName;
    private String ipAddress;
    private Integer cpuUsage;
    private Long totalMemory;
    private Long freeMemory;
    private Integer activePppoeSessions;
    private Integer activeHotspotSessions;
    private String uptime;
    private Integer latencyMs;
}