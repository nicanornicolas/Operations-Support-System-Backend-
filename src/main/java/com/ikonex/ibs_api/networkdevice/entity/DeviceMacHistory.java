package com.ikonex.ibs_api.networkdevice.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "device_mac_history",
       uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "phone_number", "mac_address"}))
public class DeviceMacHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Owning company; filled by the database from the session, never by the application. */
    @Column(name = "tenant_id", insertable = false, updatable = false)
    private java.util.UUID tenantId;

    public java.util.UUID getTenantId() { return tenantId; }

    @Column(name = "phone_number", nullable = false, length = 20)
    private String phoneNumber;

    @Column(name = "mac_address", nullable = false, length = 50)
    private String macAddress;

    @Column(name = "device_name", length = 100)
    private String deviceName;   

    @Column(name = "device_type", length = 20)
    private String deviceType = "WIFI";

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt = LocalDateTime.now();

    @Column(name = "times_used")
    private Integer timesUsed = 1;

    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    
    public String getPhoneNumber() { return phoneNumber; }
    public void setPhoneNumber(String phoneNumber) { this.phoneNumber = phoneNumber; }
    
    public String getMacAddress() { return macAddress; }
    public void setMacAddress(String macAddress) { this.macAddress = macAddress; }
    
    public String getDeviceName() { return deviceName; }
    public void setDeviceName(String deviceName) { this.deviceName = deviceName; }
    
    public String getDeviceType() { return deviceType; }
    public void setDeviceType(String deviceType) { this.deviceType = deviceType; }
    
    public LocalDateTime getLastUsedAt() { return lastUsedAt; }
    public void setLastUsedAt(LocalDateTime lastUsedAt) { this.lastUsedAt = lastUsedAt; }
    
    public Integer getTimesUsed() { return timesUsed; }
    public void setTimesUsed(Integer timesUsed) { this.timesUsed = timesUsed; }
    
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}