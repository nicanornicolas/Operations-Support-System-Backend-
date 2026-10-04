package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;

import java.util.List;

/**
 * The wizard's Preview step.
 *
 * @param unknownPlaceholders placeholders in the templates that this trigger does not provide
 * @param availablePlaceholders placeholders the author may use
 * @param audience recipient counts for campaigns; null for triggered alerts
 */
public record PreviewResponse(
        List<ChannelPreview> channels,
        List<String> unknownPlaceholders,
        List<String> availablePlaceholders,
        String sampleRecipient,
        AudiencePreviewResponse audience) {

    /** @param smsParts number of SMS messages billed per recipient (SMS only) */
    public record ChannelPreview(AlertChannel channel, String subject, String body, int characters, Integer smsParts) {
    }
}
