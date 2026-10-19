package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertType;

import java.util.List;

/** A trigger type with everything the Compose step needs to guide the author. */
public record TypeResponse(
        String code,
        String module,
        String name,
        String description,
        String category,
        String triggerMode,
        String detectionMode,
        List<String> allowedChannels,
        List<String> availableTargets,
        List<String> placeholders) {

    public static TypeResponse of(BulkAlertType t, List<String> placeholders) {
        return new TypeResponse(t.getCode(), t.getModule(), t.getName(), t.getDescription(), t.getCategory(),
                t.getTriggerMode(), t.getDetectionMode(),
                t.allowedChannelSet().stream().sorted().toList(),
                t.availableTargetSet().stream().sorted().toList(),
                placeholders);
    }
}
