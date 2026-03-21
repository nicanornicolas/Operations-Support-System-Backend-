package com.ikonex.ibs_api.networkdevice.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "hotspot_session")
public class HotspotSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "device_id", nullable = false)
    private NetworkDevice device;

    // Device identification
    @Column(name = "mac_address", nullable = false, length = 50)
    private String macAddress;

    @Column(name = "ip_address", length = 50)
    private String ipAddress;

    // Payment info
    @Column(name = "client_phone", nullable = false, length = 20)
    private String clientPhone;       // device owner

    @Column(name = "payer_phone", nullable = false, length = 20)
    private String payerPhone;        // who paid (may differ from clientPhone)

    @Column(name = "mpesa_reference", length = 100)
    private String mpesaReference;

    @Column(name = "amount_paid", precision = 10, scale = 2)
    private BigDecimal amountPaid;

    // Package info
    @Column(name = "package_id")
    private Long packageId;

    @Column(name = "package_name", length = 100)
    private String packageName;

    @Column(name = "bandwidth_profile", length = 100)
    private String bandwidthProfile;

    @Column(name = "duration_hours")
    private Integer durationHours;

    // Session lifecycle: PENDING → ACTIVE → EXPIRED / DISCONNECTED / FAILED
    @Column(name = "session_status", nullable = false, length = 20)
    private String sessionStatus = "PENDING";

    @Column(name = "started_at")
    private LocalDateTime startedAt = LocalDateTime.now();

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public NetworkDevice getDevice() { return device; }
    public void setDevice(NetworkDevice device) { this.device = device; }
    public String getMacAddress() { return macAddress; }
    public void setMacAddress(String macAddress) { this.macAddress = macAddress; }
    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }
    public String getClientPhone() { return clientPhone; }
    public void setClientPhone(String clientPhone) { this.clientPhone = clientPhone; }
    public String getPayerPhone() { return payerPhone; }
    public void setPayerPhone(String payerPhone) { this.payerPhone = payerPhone; }
    public String getMpesaReference() { return mpesaReference; }
    public void setMpesaReference(String mpesaReference) { this.mpesaReference = mpesaReference; }
    public BigDecimal getAmountPaid() { return amountPaid; }
    public void setAmountPaid(BigDecimal amountPaid) { this.amountPaid = amountPaid; }
    public Long getPackageId() { return packageId; }
    public void setPackageId(Long packageId) { this.packageId = packageId; }
    public String getPackageName() { return packageName; }
    public void setPackageName(String packageName) { this.packageName = packageName; }
    public String getBandwidthProfile() { return bandwidthProfile; }
    public void setBandwidthProfile(String bandwidthProfile) { this.bandwidthProfile = bandwidthProfile; }
    public Integer getDurationHours() { return durationHours; }
    public void setDurationHours(Integer durationHours) { this.durationHours = durationHours; }
    public String getSessionStatus() { return sessionStatus; }
    public void setSessionStatus(String sessionStatus) { this.sessionStatus = sessionStatus; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public LocalDateTime getEndedAt() { return endedAt; }
    public void setEndedAt(LocalDateTime endedAt) { this.endedAt = endedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}