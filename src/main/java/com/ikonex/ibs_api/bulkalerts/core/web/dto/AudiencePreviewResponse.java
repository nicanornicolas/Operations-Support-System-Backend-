package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import java.util.List;

/**
 * How many people a segment reaches, per channel, plus a small masked sample.
 */
public record AudiencePreviewResponse(
        String audienceType,
        long total,
        long withPhone,
        long withEmail,
        long withUserAccount,
        List<Sample> sample) {

    public record Sample(String name, String phone, String email) {
    }
}
