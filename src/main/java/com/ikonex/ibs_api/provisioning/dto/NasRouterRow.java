package com.ikonex.ibs_api.provisioning.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "NAS router row with topology ids and latest telemetry. A row can come from network_device only "
        + "(routerId null, NOT_PROVISIONED), from network_routers only (deviceId null) or from both matched.")
public class NasRouterRow {
    @Schema(description = "network_routers.idxno. Required by router monitoring, router actions, CoA and telemetry "
            + "(/api/v1/network-routers/{routerId}, /api/v1/network/monitoring/router/{routerId}/...). null when the "
            + "device was never onboarded as a router.", nullable = true)
    private Long routerId;
    @Schema(description = "network_device.id. Required by device interfaces, status, update, delete and remote "
            + "access (/api/v1/network-devices/{deviceId}/...). null for a router with no device record.", nullable = true)
    private Long deviceId;
    private String name;
    private String model;
    private String serialNumber;
    @Schema(description = "Authoritative operational status. NOT_PROVISIONED: no network_routers record (routerId null), "
            + "a provisioning task, not a connectivity failure. OFFLINE: not reachable. DEGRADED: reachable but LIVE telemetry "
            + "shows CPU >= 85% or memory >= 90%, or node status is DEGRADED/WARNING; still serving customers. ONLINE: reachable and healthy.",
            allowableValues = {"ONLINE", "DEGRADED", "OFFLINE", "NOT_PROVISIONED"})
    private String status;
    @Schema(description = "Raw reachability signal (device online flag or router node status). Informational; when it "
            + "disagrees with status, status wins. A NOT_PROVISIONED device can be online=true.")
    private Boolean online;
    private String managementIp;
    private String winboxTunnelAddress;
    private Integer winboxTunnelPort;
    @Schema(description = "Sessions online on this router, counted as on the live sessions page (hotspot sessions on "
            + "the router they were bought on, RADIUS sessions by NAS address); the router's own LIVE count when "
            + "that is higher.")
    private Integer activeSessions;
    @Schema(description = "Latest CPU %, null when telemetryStatus is UNAVAILABLE.", nullable = true)
    private Integer cpuUsage;
    @Schema(description = "Latest round-trip latency in ms, null when no telemetry.", nullable = true)
    private Integer latencyMs;
    @Schema(description = "Latest free memory in bytes, null when no telemetry.", nullable = true)
    private Long freeMemory;
    @Schema(description = "Latest total memory in bytes, null when no telemetry.", nullable = true)
    private Long totalMemory;
    private String uptime;
    @Schema(description = "When the latest telemetry snapshot was taken, UTC instant. null when none exists.", nullable = true)
    private Instant snapshotAt;
    @Schema(description = "LIVE: snapshot younger than 5 minutes (telemetry polls every 30 s). STALE: older. "
            + "UNAVAILABLE: no snapshot for this routerId (including every NOT_PROVISIONED row).",
            allowableValues = {"LIVE", "STALE", "UNAVAILABLE"})
    private String telemetryStatus;
    private String companyCode;
    private String stationName;
    @Schema(description = "Relative API paths for this row with the correct identifier already filled in. A link is null "
            + "when the identifier it needs is missing, so clients never have to choose between routerId and deviceId "
            + "or stitch rows by IP.")
    private Links links;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Links {
        @Schema(description = "GET router detail (routerId).", nullable = true)
        private String router;
        @Schema(description = "PATCH router action (routerId).", nullable = true)
        private String routerAction;
        @Schema(description = "GET latest telemetry (routerId).", nullable = true)
        private String telemetryLatest;
        @Schema(description = "GET device interfaces (deviceId).", nullable = true)
        private String deviceInterfaces;
        @Schema(description = "GET device status (deviceId).", nullable = true)
        private String deviceStatus;
        @Schema(description = "DELETE device (deviceId).", nullable = true)
        private String deviceDelete;
    }
}
