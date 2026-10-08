package com.ikonex.ibs_api.networkdevice.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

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
    private String clientPhone;       

    @Column(name = "payer_phone", nullable = false, length = 20)
    private String payerPhone;       

    @Column(name = "mpesa_reference", length = 100)
    private String mpesaReference;

    @Column(name = "voucher_code", length = 20)
    private String voucherCode;

    @Column(name = "amount_paid", precision = 10, scale = 2)
    private BigDecimal amountPaid;

    @Column(name = "package_id")
    private Long packageId;

    @Column(name = "package_name", length = 100)
    private String packageName;

    @Column(name = "bandwidth_profile", length = 100)
    private String bandwidthProfile;

    @Column(name = "duration_hours")
    private Integer durationHours;

    @Column(name = "session_status", nullable = false, length = 20)
    private String sessionStatus = "PENDING";

    @Column(name = "started_at")
    private LocalDateTime startedAt = LocalDateTime.now();

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "session_timeout")
    private Long sessionTimeout;

    /** Set while sessionStatus is PAUSED: when a person paused it. */
    @Column(name = "paused_at")
    private java.time.OffsetDateTime pausedAt;

    /** Time the session had left when it was paused; given back when it is resumed. */
    @Column(name = "paused_remaining_seconds")
    private Long pausedRemainingSeconds;

    @Column(name = "pause_count", nullable = false)
    private Integer pauseCount = 0;

    @Column(name = "concurrent_user_limit")
    private Integer concurrentUserLimit;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "data_uploaded_bytes")
    private Long dataUploadedBytes = 0L;

    @Column(name = "data_downloaded_bytes")
    private Long dataDownloadedBytes = 0L;

    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "redeemed_at")
    private LocalDateTime redeemedAt;

    @Column(name = "voucher_batch_id", length = 50)
    private String voucherBatchId;

    /** PAID | DEMO | MIGRATION | COMPENSATION (V2026092701). */
    @Column(name = "voucher_type", nullable = false, length = 20)
    private String voucherType = "PAID";

    /** Router-minted stock: redeemable only on {@link #device}. */
    @Column(name = "device_locked", nullable = false)
    private Boolean deviceLocked = false;

    public Long getId() { return id; }
    
    public Long getSessionTimeout() { return sessionTimeout; }
    public void setSessionTimeout(Long sessionTimeout) { this.sessionTimeout = sessionTimeout; }

    public java.time.OffsetDateTime getPausedAt() { return pausedAt; }
    public void setPausedAt(java.time.OffsetDateTime pausedAt) { this.pausedAt = pausedAt; }

    public Long getPausedRemainingSeconds() { return pausedRemainingSeconds; }
    public void setPausedRemainingSeconds(Long pausedRemainingSeconds) { this.pausedRemainingSeconds = pausedRemainingSeconds; }

    public Integer getPauseCount() { return pauseCount; }
    public void setPauseCount(Integer pauseCount) { this.pauseCount = pauseCount; }

    public Integer getConcurrentUserLimit() { return concurrentUserLimit; }
    public void setConcurrentUserLimit(Integer concurrentUserLimit) { this.concurrentUserLimit = concurrentUserLimit; }
    
    public Boolean getDeviceLocked() { return deviceLocked; }
    public void setDeviceLocked(Boolean deviceLocked) { this.deviceLocked = deviceLocked; }

    public UUID getPaymentId() { return paymentId; }
    public void setPaymentId(UUID paymentId) { this.paymentId = paymentId; }

    public Long getDataUploadedBytes() { return dataUploadedBytes; }
    public void setDataUploadedBytes(Long dataUploadedBytes) { this.dataUploadedBytes = dataUploadedBytes; }

    public Long getDataDownloadedBytes() { return dataDownloadedBytes; }
    public void setDataDownloadedBytes(Long dataDownloadedBytes) { this.dataDownloadedBytes = dataDownloadedBytes; }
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
    
    public String getVoucherCode() { return voucherCode; }
    public void setVoucherCode(String voucherCode) { this.voucherCode = voucherCode; }
    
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

    public LocalDateTime getRedeemedAt() { return redeemedAt; }
    public void setRedeemedAt(LocalDateTime redeemedAt) { this.redeemedAt = redeemedAt; }

    public String getVoucherBatchId() { return voucherBatchId; }
    public void setVoucherBatchId(String voucherBatchId) { this.voucherBatchId = voucherBatchId; }

    public String getVoucherType() { return voucherType; }
    public void setVoucherType(String voucherType) { this.voucherType = voucherType; }

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    public String getStationId() { return stationId; }
    public void setStationId(String stationId) { this.stationId = stationId; }

    public String getCompanyId() { return companyId; }
    public void setCompanyId(String companyId) { this.companyId = companyId; }
}
