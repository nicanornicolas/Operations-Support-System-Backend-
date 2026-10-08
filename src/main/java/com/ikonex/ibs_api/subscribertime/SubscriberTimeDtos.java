package com.ikonex.ibs_api.subscribertime;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class SubscriberTimeDtos {

    private SubscriberTimeDtos() {
    }

    public record AddMinutesRequest(
            @Schema(description = "Minutes to add (60 = one hour, 1440 = one day).") Long minutes,
            @Schema(description = "Why; required, kept in the audit log.") String reason) {
    }

    public record AddDaysRequest(
            @Schema(description = "Whole days to add. PPPoE expiry is kept as a date.") Integer days,
            String reason) {
    }

    public record ReasonRequest(String reason) {
    }

    @Schema(description = "A hotspot session after add time, pause or resume.")
    public record HotspotSessionTime(
            Long sessionId,
            String voucherCode,
            String phone,
            String packageName,
            @Schema(description = "ACTIVE or PAUSED") String status,
            @Schema(description = "When the session ends, UTC; null while paused.") Instant expiresAt,
            @Schema(description = "Time left that will be given back on resume; null unless paused.") Long pausedRemainingSeconds,
            Instant pausedAt,
            int pausesUsed,
            int pausesAllowed) {
    }

    @Schema(description = "A PPPoE subscription after add time, pause or resume.")
    public record PppoeSubscriptionTime(
            UUID subscriptionId,
            String username,
            @Schema(description = "ACTIVE, or SUSPENDED while paused") String status,
            boolean paused,
            LocalDate expiryDate,
            Integer pausedRemainingDays,
            int pausesUsed,
            int pausesAllowed) {
    }
}
