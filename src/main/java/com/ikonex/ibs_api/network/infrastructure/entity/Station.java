package com.ikonex.ibs_api.network.infrastructure.entity;

import com.fasterxml.jackson.annotation.JsonBackReference;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;
import java.time.ZonedDateTime;

@Entity
@Table(name = "stations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Station {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idxno")
    private Long idxno;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "location_idxno", nullable = false)
    @JsonBackReference
    @NotNull(message = "Location assignment is required")
    private Location location;

    @NotBlank(message = "Station name is required")
    @Size(max = 150)
    @Column(name = "name", nullable = false)
    private String name;

    @Builder.Default
    @Column(name = "power_type", nullable = false, length = 50)
    private String powerType = "GRID";

    @Builder.Default
    @Column(name = "backhaul_type", nullable = false, length = 50)
    private String backhaulType = "FIBER";

    @Builder.Default
    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @Column(name = "created_at", updatable = false)
    private ZonedDateTime createdAt;

    @Column(name = "updated_at")
    private ZonedDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = ZonedDateTime.now();
        this.updatedAt = ZonedDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = ZonedDateTime.now();
    }
}