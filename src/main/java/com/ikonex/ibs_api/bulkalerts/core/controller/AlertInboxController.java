package com.ikonex.ibs_api.bulkalerts.core.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.ikonex.ibs_api.bulkalerts.core.service.InboxService;
import com.ikonex.ibs_api.bulkalerts.core.service.TenantScope;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.AlertApiResponse;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/** The signed-in user's in-app notifications (REALTIME alerts). */
@RestController
@Tag(name = "bulk-alert-inbox", description = "In-app (realtime) notifications")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping("/api/v1/bulk-alerts/inbox")
@RequiredArgsConstructor
/** Each signed-in user's own in-app notifications. */
@org.springframework.security.access.prepost.PreAuthorize("isAuthenticated()")
public class AlertInboxController {

    private final InboxService inbox;
    private final TenantScope scope;

    @GetMapping
    public AlertApiResponse<PageResponse<InboxService.InboxItem>> list(@RequestParam(defaultValue = "0") int page,
                                                                      @RequestParam(defaultValue = "20") int size) {
        String user = scope.requireUsername();
        var result = inbox.list(user, page, size);
        return AlertApiResponse.ok("Notifications retrieved", PageResponse.of(result, item -> item));
    }

    @GetMapping("/unread-count")
    public AlertApiResponse<Map<String, Long>> unread() {
        return AlertApiResponse.ok("Unread count", Map.of("unread", inbox.unreadCount(scope.requireUsername())));
    }

    /** Live stream: events "ready" (with unread count) and "alert" (a new notification). */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        return inbox.subscribe(scope.requireUsername());
    }

    @PostMapping("/{id}/read")
    public AlertApiResponse<Void> markRead(@PathVariable Long id) {
        inbox.markRead(scope.requireUsername(), id);
        return AlertApiResponse.ok("Marked as read", null);
    }

    @PostMapping("/read-all")
    public AlertApiResponse<Map<String, Integer>> markAllRead() {
        return AlertApiResponse.ok("All marked as read", Map.of("updated", inbox.markAllRead(scope.requireUsername())));
    }
}
