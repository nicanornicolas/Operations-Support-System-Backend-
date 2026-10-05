package com.ikonex.ibs_api.systemsetup.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Events that belong to no company: SYSADMIN company switches, platform administration,
 * sign-in attempts that resolve to no company. Company events stay in {@link AuditLog}.
 */
@Getter
@Setter
@Entity
@Table(name = "platform_audit_log")
public class PlatformAuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    private String username;

    private String module;

    @Column(name = "sub_module")
    private String subModule;

    @Column(name = "action_description", columnDefinition = "TEXT")
    private String actionDescription;

    private String action;

    @Column(name = "access_time")
    private LocalDateTime accessTime;

    @Column(name = "access_to")
    private String accessTo;

    @Column(name = "station_id")
    private String stationId;
}
