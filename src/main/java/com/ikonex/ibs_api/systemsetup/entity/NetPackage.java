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

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    // Hourly, Daily, Weekly, Monthly, Special Offers, Unlimited
    @Column(name = "package_category", length = 50)
    private String packageCategory;

    // Min, hours, days, weeks, months
    @Column(name = "validity_type", length = 20)
    private String validityType;

    // e.g 1, 2, 3
    @Column(name = "validity_value")
    private Integer validityValue;

    // kbps, mbps, gbps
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

    @PrePersist
    public void prePersist() {
        if (dateCreated == null) dateCreated = LocalDateTime.now();
        if (activeStatus == null) activeStatus = true;
        if (enableBurst == null) enableBurst = false;
        if (isApproved == null) isApproved = false;
    }
}