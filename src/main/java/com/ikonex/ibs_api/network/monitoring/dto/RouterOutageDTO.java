package com.ikonex.ibs_api.network.monitoring.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

@Data
@Builder
@Schema(description = "One period in which a router did not answer health checks.")
public class RouterOutageDTO {
    private UUID id;
    @Schema(description = "network_routers.idxno of the router that went down.")
    private Long routerId;
    private String routerName;
    @Schema(description = "network_device.id linked to the router (the id hotspot sessions carry); null when not linked.")
    private Long networkDeviceId;
    private String stationId;
    private String companyId;
    @Schema(description = "OPEN while the router is down, CLOSED once it answers again.")
    private String status;
    @Schema(description = "First failed health check, UTC.")
    private Instant startedAt;
    @Schema(description = "First good health check after the outage, UTC; null while open.")
    private Instant resolvedAt;
    @Schema(description = "Length of the outage; for an open outage, up to now.")
    private long durationSeconds;
    @Schema(description = "POWER_LOSS: the router restarted. LINK_LOSS: the router stayed on and only the connection "
            + "to it was lost. UNKNOWN: still open, or the router's uptime has not been read since it came back.")
    private String cause;
    @Schema(description = "True when the router's uptime restarted during the outage; null while unknown.")
    private Boolean routerRestarted;
    @Schema(description = "PROBE when opened by the health job, MANUAL when entered by a person.")
    private String detectedBy;
    private String reason;
    @Schema(description = "PENDING: not decided yet. APPLIED: sessions were given the lost time back. NOT_ELIGIBLE: "
            + "the router stayed on, or the outage was closed by hand. REFUSED: an administrator refused it.")
    private String creditStatus;
    @Schema(description = "Hotspot sessions that were given time back.")
    private int creditedSessions;
    @Schema(description = "Minutes given back in total, each session limited to what it had left.")
    private long creditedMinutes;
    @Schema(description = "Phone numbers the outage SMS was queued for; null when no SMS was sent.")
    private Integer outageSmsCount;

    /** What happened to the outage SMS: handed to the provider, refused, expired unsent, still waiting. */
    private int outageSmsSent;
    private int outageSmsFailed;
    private int outageSmsExpired;
    private int outageSmsWaiting;

    /** The same for the "service restored" SMS. */
    private int restoredSmsSent;
    private int restoredSmsFailed;
    private int restoredSmsExpired;
    private int restoredSmsWaiting;
    @Schema(description = "Who closed the outage by hand; null when the health job closed it.")
    private String closedBy;
}
