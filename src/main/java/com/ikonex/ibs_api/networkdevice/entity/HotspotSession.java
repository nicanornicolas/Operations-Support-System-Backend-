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

    /** Set while PAUSED when the pause names its end: the session is resumed by itself then. */
    @Column(name = "resume_at")
    private java.time.OffsetDateTime resumeAt;

    /** Paused by staff with Deactivate (not one of the customer's pauses); Activate clears it. */
    @Column(name = "deactivated", nullable = false)
    private Boolean deactivated = false;

    @Column(name = "concurrent_user_limit")
    private Integer concurrentUserLimit;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "data_uploaded_bytes")
    private Long dataUploadedBytes = 0L;

    @Column(name = "data_downloaded_bytes")
    private Long dataDownloadedBytes = 0L;

    /** Bytes of the sign-ins before the current one; the data_* totals add the current one's counters. */
    @Column(name = "usage_closed_up_bytes", nullable = false)
    private Long usageClosedUpBytes = 0L;

    @Column(name = "usage_closed_down_bytes", nullable = false)
    private Long usageClosedDownBytes = 0L;

    /** RADIUS Acct-Session-Id of the current sign-in: a new one means the previous sign-in ended. */
    @Column(name = "usage_acct_session_id", length = 64)
    private String usageAcctSessionId;

    /**
     * True for a purchase whose validity starts at its first sign-in: until then expires_at is the
     * last moment it may first be used (at most the package length, and 3 hours).
     */
    @Column(name = "awaits_first_sign_in", nullable = false)
    private Boolean awaitsFirstSignIn = false;

    /** When the device first signed in with this purchase (EAT wall clock). */
    @Column(name = "first_sign_in_at")
    private LocalDateTime firstSignInAt;

    public Long getUsageClosedUpBytes() { return usageClosedUpBytes; }
    public void setUsageClosedUpBytes(Long usageClosedUpBytes) { this.usageClosedUpBytes = usageClosedUpBytes; }

    public Long getUsageClosedDownBytes() { return usageClosedDownBytes; }
    public void setUsageClosedDownBytes(Long usageClosedDownBytes) { this.usageClosedDownBytes = usageClosedDownBytes; }

    public String getUsageAcctSessionId() { return usageAcctSessionId; }
    public void setUsageAcctSessionId(String usageAcctSessionId) { this.usageAcctSessionId = usageAcctSessionId; }

    public Boolean getAwaitsFirstSignIn() { return awaitsFirstSignIn; }
    public void setAwaitsFirstSignIn(Boolean awaitsFirstSignIn) { this.awaitsFirstSignIn = awaitsFirstSignIn; }

    public LocalDateTime getFirstSignInAt() { return firstSignInAt; }
    public void setFirstSignInAt(LocalDateTime firstSignInAt) { this.firstSignInAt = firstSignInAt; }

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

    public java.time.OffsetDateTime getResumeAt() { return resumeAt; }
    public void setResumeAt(java.time.OffsetDateTime resumeAt) { this.resumeAt = resumeAt; }
    public Boolean getDeactivated() { return deactivated; }
    public void setDeactivated(Boolean deactivated) { this.deactivated = deactivated; }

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
