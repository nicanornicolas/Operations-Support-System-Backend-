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

    public record PauseRequest(
            String reason,
            @Schema(description = "Optional: when the pause ends by itself, with the time left given back. "
                    + "In the future and at most subscriber-time.pause.max-days (90) ahead.")
            java.time.OffsetDateTime resumeAt) {
    }

    @Schema(description = "The device a package should be tied to; admin and management only.")
    public record ChangeDeviceRequest(
            @Schema(description = "MAC address, AA:BB:CC:DD:EE:FF. Blank removes a hotspot package's device "
                    + "(its code then binds the device it is entered on); a TV needs one.") String macAddress,
            String reason) {
    }

    @Schema(description = "Corrected dates for a PPPoE subscription; administrators only.")
    public record CorrectDatesRequest(
            @Schema(description = "First day of the subscription; not after today.") LocalDate startDate,
            @Schema(description = "Day it ends (service stops at the start of this day); today or earlier ends it now.") LocalDate expiryDate,
            @Schema(description = "Why; required, kept in the audit log.") String reason) {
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
            int pausesAllowed,
            @Schema(description = "When a pause ends by itself, UTC; null when a person resumes it.") Instant resumeAt) {
    }

    @Schema(description = "A TV customer: one TV's paid access, with its time and connection.")
    public record TvCustomerTime(
            UUID entitlementId,
            String phone,
            String macAddress,
            String packageName,
            Long routerId,
            String routerName,
            @Schema(description = "ACTIVE or PAUSED") String status,
            @Schema(description = "When the access ends, UTC; null while paused.") Instant expiresAt,
            @Schema(description = "Time left that will be given back on resume; null unless paused.") Long pausedRemainingSeconds,
            Instant pausedAt,
            int pausesUsed,
            int pausesAllowed,
            @Schema(description = "The TV has an open RADIUS session now.") boolean online,
            String ipAddress,
            @Schema(description = "Start of the current or last RADIUS session, UTC.") Instant connectedSince,
            @Schema(description = "Last time the router reported the TV, UTC.") Instant lastSeenAt,
            @Schema(description = "Bytes the TV downloaded in its current or last session.") Long bytesDown,
            @Schema(description = "Bytes the TV uploaded in its current or last session.") Long bytesUp,
            @Schema(description = "When a pause ends by itself, UTC; null when a person resumes it.") Instant resumeAt) {
    }

    @Schema(description = "A PPPoE subscription after add time, pause or resume.")
    public record PppoeSubscriptionTime(
            UUID subscriptionId,
            String username,
            @Schema(description = "ACTIVE, or SUSPENDED while paused") String status,
            boolean paused,
            LocalDate startDate,
            LocalDate expiryDate,
            Integer pausedRemainingDays,
            int pausesUsed,
            int pausesAllowed,
            @Schema(description = "When a pause ends by itself, UTC; null when a person resumes it.") Instant resumeAt) {
    }
}
