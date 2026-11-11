package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.AddDaysRequest;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.AddMinutesRequest;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.ChangeDeviceRequest;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.CorrectDatesRequest;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.HotspotSessionTime;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.PauseRequest;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.PppoeSubscriptionTime;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.ReasonRequest;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Customer care actions on one subscriber: add time, pause, resume.
 * System administrator, company administrator (01), management (02) and staff (03);
 * never investors or customers. Every change is written to the audit log with its reason.
 */
@RequiresPermission(menu = "CUSTOMERS")
@RestController
@RequestMapping("/api/v1/subscriber-time")
@RequiredArgsConstructor
@Tag(name = "Subscriber Time", description = "Add time to, pause and resume one subscriber's session")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class SubscriberTimeController {

    private static final String BASE = "/api/v1/subscriber-time";

    private final HotspotSessionTimeService hotspotService;
    private final PppoeSubscriptionTimeService pppoeService;
    private final AuditLogService auditLogService;
    private final TvCustomerTimeService tvService;

    @GetMapping("/hotspot-sessions/paused")
    @Operation(summary = "Paused hotspot sessions in the caller's company")
    public ResponseEntity<ApiResponse<List<HotspotSessionTime>>> pausedHotspotSessions() {
        return ResponseFactory.success("Paused sessions retrieved", hotspotService.listPaused());
    }

    @GetMapping("/hotspot-sessions/{sessionId}")
    @Operation(summary = "Time state of one hotspot session, with how many pauses it has left")
    public ResponseEntity<ApiResponse<HotspotSessionTime>> hotspotSession(@PathVariable Long sessionId) {
        return ResponseFactory.success("Session retrieved", hotspotService.get(sessionId));
    }

    @PostMapping("/hotspot-sessions/{sessionId}/add-time")
    @Operation(summary = "Add minutes to an active or paused hotspot session",
            description = "More than the staff limit (default 24 hours) needs a company or system administrator: 403.")
    public ResponseEntity<ApiResponse<HotspotSessionTime>> addHotspotTime(@PathVariable Long sessionId,
                                                                           @RequestBody AddMinutesRequest request) {
        HotspotSessionTime result = hotspotService.addTime(sessionId, request.minutes(), request.reason());
        audit("Hotspot Time Added", "Added " + request.minutes() + " minutes to hotspot session " + sessionId
                + " — " + request.reason(), "/hotspot-sessions/" + sessionId + "/add-time");
        return ResponseFactory.success("Time added", result);
    }

    @PostMapping("/hotspot-sessions/{sessionId}/pause")
    @Operation(summary = "Pause a hotspot session (packages longer than one day)",
            description = "Disconnects the customer and stops the clock. 409 when the package is too short or has "
                    + "used all its pauses (3 for weekly, 5 for monthly).")
    public ResponseEntity<ApiResponse<HotspotSessionTime>> pauseHotspot(@PathVariable Long sessionId,
                                                                         @RequestBody PauseRequest request) {
        HotspotSessionTime result = hotspotService.pause(sessionId, request.reason(), request.resumeAt());
        audit("Hotspot Session Paused", "Paused hotspot session " + sessionId + resumes(request) + " — " + request.reason(),
                "/hotspot-sessions/" + sessionId + "/pause");
        return ResponseFactory.success("Session paused", result);
    }

    @PostMapping("/hotspot-sessions/{sessionId}/resume")
    @Operation(summary = "Resume a paused hotspot session with the time it had left")
    public ResponseEntity<ApiResponse<HotspotSessionTime>> resumeHotspot(@PathVariable Long sessionId) {
        HotspotSessionTime result = hotspotService.resume(sessionId);
        audit("Hotspot Session Resumed", "Resumed hotspot session " + sessionId,
                "/hotspot-sessions/" + sessionId + "/resume");
        return ResponseFactory.success("Session resumed", result);
    }

    @PostMapping("/hotspot-sessions/{sessionId}/device")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Correct or remove the device a hotspot package is tied to (admin and management)",
            description = "For a package paid from, or tied to, the wrong device. Any MAC, whatever phone paid. The wrong "
                    + "device loses its sign-in and is signed off; a blank macAddress leaves the package unbound, and "
                    + "entering its code on the right device binds it there.")
    public ResponseEntity<ApiResponse<HotspotSessionTime>> changeHotspotDevice(@PathVariable Long sessionId,
                                                                               @RequestBody ChangeDeviceRequest request) {
        HotspotSessionTime before = hotspotService.get(sessionId);
        HotspotSessionTime result = hotspotService.changeDevice(sessionId, request.macAddress(), request.reason());
        audit("Hotspot Device Corrected", "Hotspot session " + sessionId + " ("
                + before.voucherCode() + ") moved to device "
                + (request.macAddress() == null || request.macAddress().isBlank() ? "(none)" : request.macAddress().trim())
                + " — " + request.reason(), "/hotspot-sessions/" + sessionId + "/device");
        return ResponseFactory.success("Device corrected", result);
    }

    @PostMapping("/tv-customers/{entitlementId}/device")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Correct the TV address a TV package is tied to (admin and management)",
            description = "TVs sign in by their MAC: the wrong address loses its login and is signed off, the right one "
                    + "gets it. 409 when another TV with running or paused access uses the address.")
    public ResponseEntity<ApiResponse<SubscriberTimeDtos.TvCustomerTime>> changeTvDevice(@PathVariable UUID entitlementId,
                                                                                        @RequestBody ChangeDeviceRequest request) {
        SubscriberTimeDtos.TvCustomerTime before = tvService.get(entitlementId);
        SubscriberTimeDtos.TvCustomerTime result = tvService.changeDevice(entitlementId, request.macAddress(), request.reason());
        audit("TV Device Corrected", "TV " + entitlementId + " moved from " + before.macAddress() + " to "
                + result.macAddress() + " — " + request.reason(), "/tv-customers/" + entitlementId + "/device");
        return ResponseFactory.success("TV address corrected", result);
    }

    @GetMapping("/tv-customers")
    @Operation(summary = "TV customers of the caller's company: each TV with running or paused access",
            description = "One row per TV entitlement (ACTIVE or paused), with time left, router and its "
                    + "current or last RADIUS session (online, address, traffic).")
    public ResponseEntity<ApiResponse<List<SubscriberTimeDtos.TvCustomerTime>>> tvCustomers() {
        return ResponseFactory.success("TV customers retrieved", tvService.list());
    }

    @GetMapping("/tv-customers/{entitlementId}")
    @Operation(summary = "Time state of one TV, with how many pauses it has left")
    public ResponseEntity<ApiResponse<SubscriberTimeDtos.TvCustomerTime>> tvCustomer(@PathVariable UUID entitlementId) {
        return ResponseFactory.success("TV customer retrieved", tvService.get(entitlementId));
    }

    @PostMapping("/tv-customers/{entitlementId}/add-time")
    @Operation(summary = "Add minutes to a TV's running or paused access",
            description = "More than the staff limit (default 24 hours) needs a company or system administrator: 403.")
    public ResponseEntity<ApiResponse<SubscriberTimeDtos.TvCustomerTime>> addTvTime(@PathVariable UUID entitlementId,
                                                                                   @RequestBody AddMinutesRequest request) {
        SubscriberTimeDtos.TvCustomerTime result = tvService.addTime(entitlementId, request.minutes(), request.reason());
        audit("TV Time Added", "Added " + request.minutes() + " minutes to TV " + result.macAddress()
                + " — " + request.reason(), "/tv-customers/" + entitlementId + "/add-time");
        return ResponseFactory.success("Time added", result);
    }

    @PostMapping("/tv-customers/{entitlementId}/pause")
    @Operation(summary = "Pause a TV's access (packages longer than one day)",
            description = "Disconnects the TV and stops the clock. 409 when the package is too short or has used "
                    + "all its pauses (3 for weekly, 5 for monthly).")
    public ResponseEntity<ApiResponse<SubscriberTimeDtos.TvCustomerTime>> pauseTv(@PathVariable UUID entitlementId,
                                                                                 @RequestBody PauseRequest request) {
        SubscriberTimeDtos.TvCustomerTime result = tvService.pause(entitlementId, request.reason(), request.resumeAt());
        audit("TV Access Paused", "Paused TV " + result.macAddress() + resumes(request) + " — " + request.reason(),
                "/tv-customers/" + entitlementId + "/pause");
        return ResponseFactory.success("TV paused", result);
    }

    @PostMapping("/tv-customers/{entitlementId}/resume")
    @Operation(summary = "Resume a paused TV with the time it had left")
    public ResponseEntity<ApiResponse<SubscriberTimeDtos.TvCustomerTime>> resumeTv(@PathVariable UUID entitlementId) {
        SubscriberTimeDtos.TvCustomerTime result = tvService.resume(entitlementId);
        audit("TV Access Resumed", "Resumed TV " + result.macAddress(), "/tv-customers/" + entitlementId + "/resume");
        return ResponseFactory.success("TV resumed", result);
    }

    @GetMapping("/pppoe-subscriptions/{subscriptionId}")
    @Operation(summary = "Time state of one PPPoE subscription, with how many pauses it has left")
    public ResponseEntity<ApiResponse<PppoeSubscriptionTime>> pppoeSubscription(@PathVariable UUID subscriptionId) {
        return ResponseFactory.success("Subscription retrieved", pppoeService.get(subscriptionId));
    }

    @PostMapping("/pppoe-subscriptions/{subscriptionId}/add-time")
    @Operation(summary = "Add whole days to an active or paused PPPoE subscription")
    public ResponseEntity<ApiResponse<PppoeSubscriptionTime>> addPppoeTime(@PathVariable UUID subscriptionId,
                                                                           @RequestBody AddDaysRequest request) {
        PppoeSubscriptionTime result = pppoeService.addDays(subscriptionId, request.days(), request.reason());
        audit("PPPoE Time Added", "Added " + request.days() + " day(s) to PPPoE subscription " + subscriptionId
                + " — " + request.reason(), "/pppoe-subscriptions/" + subscriptionId + "/add-time");
        return ResponseFactory.success("Time added", result);
    }

    @PostMapping("/pppoe-subscriptions/{subscriptionId}/pause")
    @Operation(summary = "Pause a PPPoE subscription")
    public ResponseEntity<ApiResponse<PppoeSubscriptionTime>> pausePppoe(@PathVariable UUID subscriptionId,
                                                                         @RequestBody PauseRequest request) {
        PppoeSubscriptionTime result = pppoeService.pause(subscriptionId, request.reason(), request.resumeAt());
        audit("PPPoE Subscription Paused", "Paused PPPoE subscription " + subscriptionId + resumes(request) + " — " + request.reason(),
                "/pppoe-subscriptions/" + subscriptionId + "/pause");
        return ResponseFactory.success("Subscription paused", result);
    }

    @PostMapping("/hotspot-sessions/{sessionId}/deactivate")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Deactivate a hotspot package without losing its time (admin and management)",
            description = "Like PPPoE's Deactivate: the device is signed off and the clock stops, for any package length, "
                    + "and it is not one of the customer's pauses. Activate with /resume.")
    public ResponseEntity<ApiResponse<HotspotSessionTime>> deactivateHotspot(@PathVariable Long sessionId,
                                                                             @RequestBody SubscriberTimeDtos.ReasonRequest request) {
        HotspotSessionTime result = hotspotService.deactivate(sessionId, request.reason());
        audit("Hotspot Package Deactivated", "Deactivated hotspot session " + sessionId + " (" + result.voucherCode()
                + ") — " + request.reason(), "/hotspot-sessions/" + sessionId + "/deactivate");
        return ResponseFactory.success("Package deactivated. Its time is kept until it is activated again.", result);
    }

    @PostMapping("/hotspot-sessions/{sessionId}/correct-dates")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @Operation(summary = "Correct when an active hotspot package started and ends (administrators)",
            description = "May shorten; records no payment. An end at or before now ends the package now.")
    public ResponseEntity<ApiResponse<HotspotSessionTime>> correctHotspotDates(@PathVariable Long sessionId,
                                                                               @RequestBody SubscriberTimeDtos.CorrectTimesRequest request) {
        HotspotSessionTime before = hotspotService.get(sessionId);
        HotspotSessionTime result = hotspotService.correctDates(sessionId, request.startsAt(), request.endsAt(), request.reason());
        audit("Hotspot Dates Corrected", "Corrected hotspot session " + sessionId + " (" + before.voucherCode() + ") from "
                + before.startedAt() + ".." + before.expiresAt() + " to " + request.startsAt() + ".." + request.endsAt()
                + " — " + request.reason(), "/hotspot-sessions/" + sessionId + "/correct-dates");
        return ResponseFactory.success("ACTIVE".equals(result.status()) ? "Package dates corrected"
                : "Package ended: the end you gave has passed", result);
    }

    @PostMapping("/tv-customers/{entitlementId}/deactivate")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Deactivate a TV without losing its time (admin and management)",
            description = "The TV's login is removed and it is signed off; the clock stops, for any package length. Not one of "
                    + "the customer's pauses. Activate with /resume.")
    public ResponseEntity<ApiResponse<SubscriberTimeDtos.TvCustomerTime>> deactivateTv(@PathVariable UUID entitlementId,
                                                                                      @RequestBody SubscriberTimeDtos.ReasonRequest request) {
        SubscriberTimeDtos.TvCustomerTime result = tvService.deactivate(entitlementId, request.reason());
        audit("TV Access Deactivated", "Deactivated TV " + result.macAddress() + " — " + request.reason(),
                "/tv-customers/" + entitlementId + "/deactivate");
        return ResponseFactory.success("TV deactivated. Its time is kept until it is activated again.", result);
    }

    @PostMapping("/tv-customers/{entitlementId}/end")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "End a TV's package now; the time left is lost (admin and management)",
            description = "Like the hotspot Disconnect. The TV is signed off within a minute by the expiry sweep.")
    public ResponseEntity<ApiResponse<Void>> endTv(@PathVariable UUID entitlementId,
                                                   @RequestBody SubscriberTimeDtos.ReasonRequest request) {
        SubscriberTimeDtos.TvCustomerTime before = tvService.get(entitlementId);
        tvService.endNow(entitlementId, request.reason());
        audit("TV Package Ended", "Ended the package of TV " + before.macAddress() + " (" + before.packageName() + ") — "
                + request.reason(), "/tv-customers/" + entitlementId + "/end");
        return ResponseFactory.success("Package ended. The TV is signed off within a minute.", null);
    }

    @PostMapping("/tv-customers/{entitlementId}/correct-dates")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @Operation(summary = "Correct when a TV's access started and ends (administrators)",
            description = "May shorten; records no payment. An end at or before now ends the access within a minute.")
    public ResponseEntity<ApiResponse<SubscriberTimeDtos.TvCustomerTime>> correctTvDates(@PathVariable UUID entitlementId,
                                                                                        @RequestBody SubscriberTimeDtos.CorrectTimesRequest request) {
        SubscriberTimeDtos.TvCustomerTime before = tvService.get(entitlementId);
        SubscriberTimeDtos.TvCustomerTime result = tvService.correctDates(entitlementId, request.startsAt(), request.endsAt(),
                request.reason());
        audit("TV Dates Corrected", "Corrected TV " + result.macAddress() + " from " + before.startsAt() + ".."
                + before.expiresAt() + " to " + request.startsAt() + ".." + request.endsAt() + " — " + request.reason(),
                "/tv-customers/" + entitlementId + "/correct-dates");
        return ResponseFactory.success("TV dates corrected", result);
    }

    @PostMapping("/pppoe-subscriptions/{subscriptionId}/correct-dates")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @Operation(summary = "Correct the start and expiry dates of an active PPPoE subscription (administrators)")
    public ResponseEntity<ApiResponse<PppoeSubscriptionTime>> correctPppoeDates(@PathVariable UUID subscriptionId,
                                                                               @RequestBody CorrectDatesRequest request) {
        PppoeSubscriptionTime before = pppoeService.get(subscriptionId);
        PppoeSubscriptionTime result = pppoeService.correctDates(subscriptionId, request.startDate(), request.expiryDate(),
                request.reason());
        audit("PPPoE Dates Corrected", "Corrected PPPoE subscription " + subscriptionId + " of " + result.username()
                + " from " + before.startDate() + ".." + before.expiryDate()
                + " to " + result.startDate() + ".." + result.expiryDate() + " — " + request.reason(),
                "/pppoe-subscriptions/" + subscriptionId + "/correct-dates");
        return ResponseFactory.success("Subscription dates corrected", result);
    }

    @PostMapping("/pppoe-subscriptions/{subscriptionId}/resume")
    @Operation(summary = "Resume a paused PPPoE subscription with the days it had left")
    public ResponseEntity<ApiResponse<PppoeSubscriptionTime>> resumePppoe(@PathVariable UUID subscriptionId) {
        PppoeSubscriptionTime result = pppoeService.resume(subscriptionId);
        audit("PPPoE Subscription Resumed", "Resumed PPPoE subscription " + subscriptionId,
                "/pppoe-subscriptions/" + subscriptionId + "/resume");
        return ResponseFactory.success("Subscription resumed", result);
    }

    private static String resumes(PauseRequest request) {
        return request.resumeAt() == null ? "" : ", resumes by itself at " + request.resumeAt();
    }

    private void audit(String title, String detail, String path) {
        auditLogService.log(SecurityUtils.getCurrentUsername(), AuditModules.CUSTOMER, title,
                AuditModules.Action.POST, detail, BASE + path, true);
    }
}
