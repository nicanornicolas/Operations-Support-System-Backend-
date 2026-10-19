package com.ikonex.ibs_api.bulkalerts.core.domain;

/** State of one message in bulk_alert_logs. PENDING rows form the send queue. */
public enum DeliveryStatus {
    PENDING,
    SENDING,
    SENT,
    FAILED,
    /** Not attempted: no contact on record, opted out, no setup configured, ... */
    SKIPPED,
    CANCELLED;

    public boolean isFinal() {
        return this == SENT || this == FAILED || this == SKIPPED || this == CANCELLED;
    }
}
