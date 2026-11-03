package com.ikonex.ibs_api.networkdevice.dto;

import java.time.Instant;

/**
 * Answer to the captive portal's reconnect check. Public: it says how much time the device
 * has left and nothing that identifies the customer (no phone number, no voucher code).
 */
public class ReconnectResponse {
    private boolean hasActiveSession;
    private String message;
    private Instant expiresAt;
    private Long minutesRemaining;
    private String packageName;

    public boolean isHasActiveSession() { return hasActiveSession; }
    public void setHasActiveSession(boolean h) { this.hasActiveSession = h; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public Long getMinutesRemaining() { return minutesRemaining; }
    public void setMinutesRemaining(Long minutesRemaining) { this.minutesRemaining = minutesRemaining; }
    public String getPackageName() { return packageName; }
    public void setPackageName(String packageName) { this.packageName = packageName; }
}
