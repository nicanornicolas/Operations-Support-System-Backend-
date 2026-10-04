package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * Optional body for "Send now": who receives THIS send. Nothing here is saved on
 * the campaign, so one template can be sent to different people each time.
 * <ul>
 *   <li>emails and/or phones: send to exactly these addresses (a custom list);</li>
 *   <li>or audienceType (+ filter): send to a live audience, e.g. ACTIVE, EXPIRED,
 *       EXPIRING_IN_DAYS {"days": 3}, BY_STATION {"stationId": "..."};</li>
 *   <li>no body: use the audience saved on the campaign.</li>
 * </ul>
 */
public record SendRequest(
        @Size(max = 50000, message = "at most 50000 emails per send") List<String> emails,
        @Size(max = 50000, message = "at most 50000 phones per send") List<String> phones,
        @Size(max = 30) String audienceType,
        Map<String, Object> filter) {

    public boolean hasList() {
        return (emails != null && !emails.isEmpty()) || (phones != null && !phones.isEmpty());
    }

    public boolean hasAudience() {
        return audienceType != null && !audienceType.isBlank();
    }
}
