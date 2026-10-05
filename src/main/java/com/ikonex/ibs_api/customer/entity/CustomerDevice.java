package com.ikonex.ibs_api.customer.entity;

import com.ikonex.ibs_api.customer.enums.CustomerDeviceStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "customer_devices")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomerDevice {

    /** Owning company; filled by the database from the customer, never by the application. */
    @Column(name = "tenant_id", insertable = false, updatable = false)
    private java.util.UUID tenantId;

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "customer_devices_seq")
    @SequenceGenerator(name = "customer_devices_seq", sequenceName = "customer_devices_idxno_seq", allocationSize = 1)
    private Long idxno;

    @Column(name = "customer_idxno", nullable = false)
    private Long customerIdxno;

    @Column(name = "mac_address", nullable = false, unique = true, length = 17)
    private String macAddress;

    @Column(name = "service_type", length = 20)
    private String serviceType = "HOTSPOT";

    @Column(name = "package_id")
    private Long packageId;

    @Column(name = "device_name", nullable = false, length = 100)
    private String deviceName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private CustomerDeviceStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (status == null) {
            status = CustomerDeviceStatus.ACTIVE;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
