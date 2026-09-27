package com.ikonex.ibs_api.networkdevice.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class HotspotSessionResponse {

    private Long sessionId;
    private String macAddress;
    private String clientPhone;
    private String payerPhone;
    private String packageName;
    private BigDecimal amountPaid;
    private String sessionStatus;
    private LocalDateTime startedAt;
    private LocalDateTime expiresAt;
    private long minutesRemaining;
    private String mpesaReference;
    private String voucherCode;
    private Integer concurrentUserLimit;
    private Long durationSeconds;
    private Long dataUploadedBytes;
    private Long dataDownloadedBytes;
    private String ipAddress;
    private LocalDateTime redeemedAt;
    private LocalDateTime createdAt;
    private String voucherBatchId;
    private String voucherType;
    private String voucherState;
    private String packageSpeedLabel;
    private String packageValidityLabel;
    private String packageCurrencyAmount;

    public Long getSessionId() { return sessionId; }
    public void setSessionId(Long sessionId) { this.sessionId = sessionId; }
    
    public String getMacAddress() { return macAddress; }
    public void setMacAddress(String macAddress) { this.macAddress = macAddress; }
    
    public String getClientPhone() { return clientPhone; }
    public void setClientPhone(String clientPhone) { this.clientPhone = clientPhone; }
    
    public String getPayerPhone() { return payerPhone; }
    public void setPayerPhone(String payerPhone) { this.payerPhone = payerPhone; }
    
    public String getPackageName() { return packageName; }
    public void setPackageName(String packageName) { this.packageName = packageName; }
    
    public BigDecimal getAmountPaid() { return amountPaid; }
    public void setAmountPaid(BigDecimal amountPaid) { this.amountPaid = amountPaid; }
    
    public String getSessionStatus() { return sessionStatus; }
    public void setSessionStatus(String sessionStatus) { this.sessionStatus = sessionStatus; }
    
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    
    public long getMinutesRemaining() { return minutesRemaining; }
    public void setMinutesRemaining(long minutesRemaining) { this.minutesRemaining = minutesRemaining; }
    
    public String getMpesaReference() { return mpesaReference; }
    public void setMpesaReference(String mpesaReference) { this.mpesaReference = mpesaReference; }
    
    public String getVoucherCode() { return voucherCode; }
    public void setVoucherCode(String voucherCode) { this.voucherCode = voucherCode; }

    public Integer getConcurrentUserLimit() { return concurrentUserLimit; }
    public void setConcurrentUserLimit(Integer concurrentUserLimit) { this.concurrentUserLimit = concurrentUserLimit; }

    public Long getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(Long durationSeconds) { this.durationSeconds = durationSeconds; }

    public Long getDataUploadedBytes() { return dataUploadedBytes; }
    public void setDataUploadedBytes(Long dataUploadedBytes) { this.dataUploadedBytes = dataUploadedBytes; }

    public Long getDataDownloadedBytes() { return dataDownloadedBytes; }
    public void setDataDownloadedBytes(Long dataDownloadedBytes) { this.dataDownloadedBytes = dataDownloadedBytes; }

    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }

    public LocalDateTime getRedeemedAt() { return redeemedAt; }
    public void setRedeemedAt(LocalDateTime redeemedAt) { this.redeemedAt = redeemedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public String getVoucherBatchId() { return voucherBatchId; }
    public void setVoucherBatchId(String voucherBatchId) { this.voucherBatchId = voucherBatchId; }

    public String getVoucherType() { return voucherType; }
    public void setVoucherType(String voucherType) { this.voucherType = voucherType; }

    public String getVoucherState() { return voucherState; }
    public void setVoucherState(String voucherState) { this.voucherState = voucherState; }

    public String getPackageSpeedLabel() { return packageSpeedLabel; }
    public void setPackageSpeedLabel(String packageSpeedLabel) { this.packageSpeedLabel = packageSpeedLabel; }

    public String getPackageValidityLabel() { return packageValidityLabel; }
    public void setPackageValidityLabel(String packageValidityLabel) { this.packageValidityLabel = packageValidityLabel; }

    public String getPackageCurrencyAmount() { return packageCurrencyAmount; }
    public void setPackageCurrencyAmount(String packageCurrencyAmount) { this.packageCurrencyAmount = packageCurrencyAmount; }

    private String stationId;
    private String companyId;

    public String getStationId() { return stationId; }
    public void setStationId(String stationId) { this.stationId = stationId; }

    public String getCompanyId() { return companyId; }
    public void setCompanyId(String companyId) { this.companyId = companyId; }
}
