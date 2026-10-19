package com.ikonex.ibs_api.bulkalerts.core.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** A trigger type (OTP, HOTSPOT_PURCHASE, MANUAL, ...). Registered by scripts, read-only at runtime. */
@Getter
@Setter
@Entity
@Table(name = "bulk_alert_types")
public class BulkAlertType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    @Column(nullable = false, unique = true, length = 50)
    private String code;

    @Column(nullable = false, length = 30)
    private String module;

    @Column(nullable = false, length = 100)
    private String name;

    private String description;

    @Column(nullable = false, length = 20)
    private String category;

    @Column(name = "trigger_mode", nullable = false, length = 20)
    private String triggerMode;

    @Column(name = "detection_mode", nullable = false, length = 20)
    private String detectionMode;

    @Column(name = "source_entity", length = 50)
    private String sourceEntity;

    @Column(name = "allowed_channels", nullable = false, length = 50)
    private String allowedChannels;

    @Column(name = "available_targets", nullable = false, length = 100)
    private String availableTargets;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<String> placeholders = new ArrayList<>();

    @Column(name = "is_system", nullable = false)
    private boolean system;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public Set<String> allowedChannelSet() {
        return splitCodes(allowedChannels);
    }

    public Set<String> availableTargetSet() {
        return splitCodes(availableTargets);
    }

    public boolean isMarketing() {
        return "MARKETING".equalsIgnoreCase(category);
    }

    private static Set<String> splitCodes(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(String::toUpperCase)
                .collect(Collectors.toUnmodifiableSet());
    }
}
