package com.ikonex.ibs_api.bulkalerts.core.spi;

import java.util.List;
import java.util.Map;

/**
 * Host-system audiences for manual/scheduled campaigns (the wizard's Audience step).
 * IBS registers segments such as ACTIVE, EXPIRING_IN_DAYS, BY_STATION.
 */
public interface AlertAudienceProvider {

    /** Segments this host offers, shown in the Audience step. */
    List<AudienceDefinition> audiences();

    /**
     * Recipients of a segment, always restricted to the given tenant.
     *
     * @param limit maximum rows to return; 0 means no limit
     * @throws IllegalArgumentException for an unknown segment or an invalid filter
     */
    List<AlertRecipient> resolve(String tenantId, String audienceType, Map<String, Object> filter, int limit);

    long count(String tenantId, String audienceType, Map<String, Object> filter);

    /**
     * @param filterFields filter keys the segment reads, e.g. ["days"], ["stationId"]
     */
    record AudienceDefinition(String code, String label, String description, List<String> filterFields) {
    }
}
