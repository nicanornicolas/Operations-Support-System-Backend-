package com.ikonex.ibs_api.common.search;

import java.util.Map;

/**
 * One omni-search hit. Carry only presentation + navigation data — never
 * payment secrets, credentials, or encrypted payloads.
 */
public record SearchResultItem(
        String id,
        String title,
        String subtitle,
        String category,
        String statusPill,
        String statusColor,
        String navigationUrl,
        Map<String, String> metadata) {

    public static final String CATEGORY_SUBSCRIBER = "SUBSCRIBER";
    public static final String CATEGORY_ROUTER = "ROUTER";
    public static final String CATEGORY_CPE = "CPE";
    public static final String CATEGORY_PAYMENT = "PAYMENT";
    public static final String CATEGORY_TICKET = "TICKET";
}