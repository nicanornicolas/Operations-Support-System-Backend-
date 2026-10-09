package com.ikonex.ibs_api.network.monitoring.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.ZonedDateTime;

@Entity
@Table(name = "router_health_snapshots")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RouterHealthSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idxno")
    private Long idxno;

    @Column(name = "router_id", nullable = false)
    private Long routerId;

    @Column(name = "cpu_usage", nullable = false)
    private Integer cpuUsage;

    @Column(name = "total_memory", nullable = false)
    private Long totalMemory;

    @Column(name = "free_memory", nullable = false)
    private Long freeMemory;

    @Column(name = "temperature", precision = 5, scale = 2)
    private BigDecimal temperature;

    @Builder.Default
    @Column(name = "active_pppoe_sessions")
    private Integer activePppoeSessions = 0;

    @Builder.Default
    @Column(name = "active_hotspot_sessions")
    private Integer activeHotspotSessions = 0;

    @Column(name = "uptime", nullable = false, length = 50)
    private String uptime;

    @Builder.Default
    @Column(name = "latency_ms")
    private Integer latencyMs = 0;

    /** False when the router did not answer this collection; the measurements are then zero. */
    @Builder.Default
    @Column(name = "reachable", nullable = false)
    private Boolean reachable = true;

    @Column(name = "packet_loss_pct")
    private Integer packetLossPct;

    @Column(name = "total_disk")
    private Long totalDisk;

    @Column(name = "free_disk")
    private Long freeDisk;

    @Column(name = "routeros_version", length = 60)
    private String routerOsVersion;

    @Column(name = "wan_rx_bps")
    private Long wanRxBps;

    @Column(name = "wan_tx_bps")
    private Long wanTxBps;

    @Column(name = "created_at", updatable = false)
    private ZonedDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = ZonedDateTime.now();
    }
}