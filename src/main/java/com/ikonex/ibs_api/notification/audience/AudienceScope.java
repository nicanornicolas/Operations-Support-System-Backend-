package com.ikonex.ibs_api.notification.audience;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;
import java.util.Set;

/**
 * The part of a company's network a message goes to. Every list narrows the one before it;
 * an empty list means "all". A person is in scope when the MikroTik (or, for a customer
 * account with no MikroTik, the station) they belong to is.
 *
 * @param regionIds          regions.idxno
 * @param locationIds        locations.idxno
 * @param stationIds         stations.idxno
 * @param deviceIds          network_device.id (the MikroTik)
 * @param kinds              PPPOE (subscribers), HOTSPOT (numbers that bought or redeemed
 *                           hotspot access), ACCOUNT (customer accounts with no PPPoE line);
 *                           empty = all three
 * @param hotspotWithinDays  hotspot buyers only when their last purchase was this recent; null = any time
 */
public record AudienceScope(List<Long> regionIds, List<Long> locationIds, List<Long> stationIds,
                            List<Long> deviceIds, Set<String> kinds, Integer hotspotWithinDays) {

    public static final Set<String> KINDS = Set.of("PPPOE", "HOTSPOT", "ACCOUNT");

    public static AudienceScope everyone() {
        return new AudienceScope(List.of(), List.of(), List.of(), List.of(), Set.of(), null);
    }

    /** The same scope with nulls replaced by "all" and unknown customer types dropped. */
    public AudienceScope normalised() {
        return new AudienceScope(clean(regionIds), clean(locationIds), clean(stationIds), clean(deviceIds),
                kinds == null ? Set.of() : kinds.stream().filter(k -> k != null && KINDS.contains(k.toUpperCase()))
                        .map(String::toUpperCase).collect(java.util.stream.Collectors.toUnmodifiableSet()),
                hotspotWithinDays == null || hotspotWithinDays <= 0 ? null : Math.min(hotspotWithinDays, 3650));
    }

    @JsonIgnore
    public boolean isEveryone() {
        AudienceScope s = normalised();
        return s.regionIds.isEmpty() && s.locationIds.isEmpty() && s.stationIds.isEmpty() && s.deviceIds.isEmpty()
                && (s.kinds.isEmpty() || s.kinds.size() == KINDS.size()) && s.hotspotWithinDays == null;
    }

    public boolean includes(String kind) {
        return kinds == null || kinds.isEmpty() || kinds.contains(kind);
    }

    private static List<Long> clean(List<Long> ids) {
        return ids == null ? List.of() : ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
    }
}
