package com.ikonex.ibs_api.networkdevice.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One hotspot session / voucher row (voucher list, print, export, create, portal
 * status). Timestamps are UTC instants ({@code ...Z}); the DB stores
 * Africa/Nairobi wall clock and {@code ApiTime.fromEat} converts it.
 */
@Schema(description = "Hotspot session or voucher. Timestamps are UTC ISO-8601 instants.")
public class HotspotSessionResponse {

    @Schema(description = "Stable numeric row id (hotspot_session.id).")
    private Long sessionId;
    @Schema(description = "Bound device MAC. For an unredeemed minted voucher this is a placeholder equal to the voucher code.")
    private String macAddress;
    private String clientPhone;
    private String payerPhone;
    private String packageName;
    @DecimalString
    @Schema(description = "KES decimal string, scale 2.", type = "string", example = "50.00")
    private BigDecimal amountPaid;
    @Schema(description = "Raw lifecycle status: PENDING | ACTIVE | EXPIRED | DISCONNECTED | REVOKED | FAILED.")
    private String sessionStatus;
    @Schema(description = "Instant. For minted vouchers: mint time (the validity clock starts here). "
            + "For purchases: payment activation time.")
    private Instant startedAt;
    @Schema(description = "Instant. Minted vouchers: mint time + package duration (shelf life == validity; "
            + "redemption does not extend it). Purchases: activation time + package duration.")
    private Instant expiresAt;
    @Schema(description = "Whole minutes until expiresAt, computed against Africa/Nairobi now; 0 unless status ACTIVE.")
    private long minutesRemaining;
    private String mpesaReference;
    @Schema(description = "Voucher code the customer types. Unique per live voucher; a display value, but also the RADIUS username.")
    private String voucherCode;
    private Integer concurrentUserLimit;
    private Long durationSeconds;
    @DecimalString
    @Schema(description = "Integer string (bytes).", type = "string", example = "1048576")
    private Long dataUploadedBytes;
    @DecimalString
    @Schema(description = "Integer string (bytes).", type = "string", example = "1048576")
    private Long dataDownloadedBytes;
    private String ipAddress;
    @Schema(description = "Instant of first activation; null until redeemed. Drives usedCodes in voucher statistics.")
    private Instant redeemedAt;
    @Schema(description = "Instant the row was created (minted or payment initiated).")
    private Instant createdAt;
    @Schema(description = "Stable batch identifier. Minted: VBH-yyyyMMdd-HHmmss-XXXXXX (unique; older rows lack the suffix). "
            + "M-Pesa purchases: HOT-<paymentId>. Use it as a filter key, not only as a label.")
    private String voucherBatchId;
    @Schema(description = "PAID | DEMO")
    private String voucherType;
    @Schema(description = "Derived: UNUSED (ACTIVE, not redeemed) | USED (ACTIVE, redeemed or bound) | EXPIRED | VOID "
            + "(DISCONNECTED/REVOKED) | PENDING | FAILED.")
    private String voucherState;
    private String packageSpeedLabel;
    private String packageValidityLabel;
    @Schema(description = "Display string, e.g. \"Ksh 50\". Not for arithmetic.")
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

    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }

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

    public Instant getRedeemedAt() { return redeemedAt; }
    public void setRedeemedAt(Instant redeemedAt) { this.redeemedAt = redeemedAt; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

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
