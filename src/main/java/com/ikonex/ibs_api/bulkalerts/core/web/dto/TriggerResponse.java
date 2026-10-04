package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.service.AlertDispatcher;

/**
 * @param platformTemplate true when the platform default template was used because
 *                         the company has none of its own
 */
public record TriggerResponse(
        AlertDispatcher.Status status,
        String alertNo,
        boolean platformTemplate,
        int queued,
        int skipped,
        int duplicates,
        String detail) {

    public static TriggerResponse of(AlertDispatcher.Result r) {
        return new TriggerResponse(r.status(), r.alertNo(), r.platformTemplate(),
                r.outcome().queued(), r.outcome().skipped(), r.outcome().duplicates(), r.detail());
    }
}
