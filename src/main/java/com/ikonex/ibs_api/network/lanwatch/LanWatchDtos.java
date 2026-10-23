package com.ikonex.ibs_api.network.lanwatch;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

public final class LanWatchDtos {

    private LanWatchDtos() {
    }

    @Schema(description = "The latest check of one router's customer network.")
    public record RouterLanHealth(
            Long routerId,
            String routerName,
            String companyId,
            @Schema(description = "OK, ATTENTION (something is wrong on the customer network), or UNKNOWN "
                    + "(the router could not be read at the last check, or the last check is old).") String status,
            @Schema(description = "When the router was last read successfully; null when it never was.") Instant checkedAt,
            @Schema(description = "Why the latest check failed; null when it succeeded.") String error,
            @Schema(description = "Customer devices currently seen on the hotspot, signed in or not. Access points and "
                    + "other equipment are not counted.") Integer devicesOnHotspot,
            @Schema(description = "Of those, customer devices holding an address the router did not give out. They "
                    + "cannot reach the payment page or the internet properly. Should be 0. Equipment showing its own "
                    + "address is not counted here.") Integer devicesOnWrongAddress,
            @Schema(description = "Devices answering as a DHCP server besides the router. Must be 0.") Integer unauthorisedDhcpServers,
            @Schema(description = "Watched access points seen recently, counted per device (a device's several "
                    + "addresses count once).") int accessPointsSeen,
            @Schema(description = "Watched access points not seen for longer than the limit, per device.") int accessPointsNotSeen,
            @Schema(description = "Minutes without being seen after which an access point counts as not seen.") int notSeenAfterMinutes,
            @Schema(description = "Can the router sign customers in? WORKING: the RADIUS server answered its requests "
                    + "lately. NOT_WORKING: requests went unanswered and none was answered, so no customer can sign in. "
                    + "NO_ATTEMPTS: nobody tried lately. NOT_SET_UP: the hotspot has no RADIUS server on the router. "
                    + "UNKNOWN: the counters could not be read, or there are not two checks to compare yet.") String signInStatus,
            @Schema(description = "Sign-in requests the server answered in the last minutes (yes or no).") long signInAnswered,
            @Schema(description = "Sign-in requests that got no usable answer in the last minutes.") long signInUnanswered,
            @Schema(description = "What the router says is wrong with its RADIUS entry; null when nothing.") String signInNote,
            @Schema(description = "Length of the window the sign-in figures cover, in minutes.") int signInWindowMinutes,
            @Schema(description = "Was the router given the RADIUS password the server uses now? CURRENT, OUT_OF_DATE "
                    + "(the server refuses every sign-in from it: run Reprovision Router) or UNKNOWN (set up before this "
                    + "was recorded, and not reprovisioned since).") String radiusPasswordStatus,
            @Schema(description = "When the router was last given a RADIUS password; null when unknown.") Instant radiusPasswordSetAt,
            @Schema(description = "How: ZTP, REPROVISION, DIRECT_LINK or MANUAL_PUSH; null when unknown.") String radiusPasswordSetBy,
            @Schema(description = "Is the router's clock right? Session times come from it: a wrong clock shows paying "
                    + "customers as \"Paid, not connected\" and online customers as offline. OK: right and kept right by a "
                    + "time server. WRONG: further off than the tolerance at the last check and could not be set. "
                    + "NO_TIME_SERVER: right now, but the router cannot reach a time server, so it will be wrong after "
                    + "its next restart (the check sets it again within minutes). UNKNOWN: not read.") String clockStatus,
            @Schema(description = "Router time minus server time at the last check, in seconds, before any correction; "
                    + "negative when the router is slow. Null when not read.") Integer clockOffsetSeconds,
            @Schema(description = "The router's NTP client status (synchronized, waiting, ...), DISABLED when off, null "
                    + "when not read.") String ntpStatus,
            @Schema(description = "The last time, within 7 days, the check found the clock wrong and set it; null when "
                    + "it never had to.") Instant clockCorrectedAt,
            @Schema(description = "How far it was off then, in seconds (negative: slow).") Integer clockCorrectedBySeconds) {
    }

    @Schema(description = "One access point (or other network equipment) seen behind a router.")
    public record AccessPoint(
            Long id,
            Long routerId,
            String macAddress,
            String vendor,
            @Schema(description = "Name or place given by a person; null until someone names it.") String label,
            boolean watched,
            @Schema(description = "SEEN, NOT_SEEN (watched and silent for longer than the limit) or IGNORED.") String status,
            @Schema(description = "True while the router's DHCP alert keeps reporting this device as a DHCP server.") boolean actingAsDhcpServer,
            Instant dhcpServerSeenAt,
            String onInterface,
            Instant firstSeenAt,
            Instant lastSeenAt,
            @Schema(description = "The device's other addresses (its other ports and radios). One device, counted once.")
            List<String> otherMacAddresses) {
    }

    public record HistoryPoint(Instant at, Integer devicesOnHotspot, Integer devicesOnWrongAddress,
                               Integer unauthorisedDhcpServers) {
    }

    public record RouterLanDetail(RouterLanHealth health, List<AccessPoint> accessPoints, List<HistoryPoint> history) {
    }

    public record UpdateAccessPointRequest(
            @Schema(description = "Name or place, up to 120 characters; empty clears it. Omit to leave as is.") String label,
            @Schema(description = "false = stop watching this device. Omit to leave as is.") Boolean watched) {
    }
}
