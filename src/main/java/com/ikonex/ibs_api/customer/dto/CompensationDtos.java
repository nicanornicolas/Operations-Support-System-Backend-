package com.ikonex.ibs_api.customer.dto;

/** Outage compensation payloads — whole-day credits on pppoe_subscriptions. */
public final class CompensationDtos {

    private CompensationDtos() {
    }

    /** Exactly one of {@code deviceId} / {@code stationId}, extensionHours 1..72. */
    public record BulkCompensationRequest(
            Long stationId,
            Long deviceId,
            Integer extensionHours,
            String reason,
            Boolean notifyBySms) {
    }

    /** Read-only pre-flight (Count-this-before-you-extend). */
    public record CompensationPreview(
            int affectedSubscriptions,
            int extensionDays,
            String scopeLabel) {
    }

    public record CompensationResult(
            int affectedSubscriptions,
            int extensionDays,
            int notified) {
    }
}