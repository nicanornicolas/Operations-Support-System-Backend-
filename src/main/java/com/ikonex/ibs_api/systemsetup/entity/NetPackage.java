package com.ikonex.ibs_api.systemsetup.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "net_packages")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NetPackage {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "net_packages_seq")
    @SequenceGenerator(name = "net_packages_seq", sequenceName = "net_packages_idxno_seq", allocationSize = 1)
    private Long idxno;

    @Column(name = "package_name", nullable = false, length = 150)
    private String packageName;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    @Column(name = "package_category", length = 50)
    private String packageCategory;

    @Column(name = "service_type", length = 20)
    private String serviceType;

    @Column(name = "validity_type", length = 20)
    private String validityType;

    @Column(name = "validity_value")
    private Integer validityValue;

    @Column(name = "bandwidth_type", length = 50)
    private String bandwidthType;

    @Column(name = "active_status")
    private Boolean activeStatus = true;

    @Column(name = "speed_download")
    private Integer speedDownload;

    @Column(name = "speed_upload")
    private Integer speedUpload;

    @Column(name = "enable_burst")
    private Boolean enableBurst = false;

    @Column(name = "rate_limit", length = 50)
    private String rateLimit;

    @Column(name = "burst_limit", length = 50)
    private String burstLimit;

    @Column(name = "burst_threshold", length = 50)
    private String burstThreshold;

    @Column(name = "burst_time", length = 50)
    private String burstTime;

    @Column(name = "date_created")
    private LocalDateTime dateCreated;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Column(name = "approved_by", length = 100)
    private String approvedBy;

    @Column(name = "is_approved")
    private Boolean isApproved = false;

    @Column(name = "max_devices")
    @Builder.Default
    private Integer maxDevices = 1;

    // RADIUS quota/policy columns (V2026080302). Pushed into radcheck/radreply at provisioning.
    @Column(name = "idle_timeout_seconds")
    private Integer idleTimeoutSeconds;

    @Column(name = "acct_interim_interval_seconds")
    private Integer acctInterimIntervalSeconds;

    @Column(name = "data_cap_mb")
    private Long dataCapMb;

    @Column(name = "login_time_window", length = 100)
    private String loginTimeWindow;

    /**
     * Where the package is offered: ALL = every router of the company (also routers added
     * later); SELECTED = only the routers listed in net_package_routers.
     */
    @Column(name = "router_scope", nullable = false, length = 10)
    @lombok.Builder.Default
    private String routerScope = "ALL";

    @PrePersist
    public void prePersist() {
        if (dateCreated == null) dateCreated = LocalDateTime.now();
        if (activeStatus == null) activeStatus = true;
        if (enableBurst == null) enableBurst = false;
        if (isApproved == null) isApproved = false;
        if (maxDevices == null) maxDevices = 1;
        if (serviceType == null || serviceType.isBlank()) {
            serviceType = "TV".equalsIgnoreCase(packageCategory) ? "TV" : "HOTSPOT";
        }
    }
}
