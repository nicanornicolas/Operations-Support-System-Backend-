package com.ikonex.ibs_api.common.search;

import java.util.List;

/** Unified omni-search response — per-category bounded, interleaved. */
public record OmniSearchResponse(
        String query,
        long executionTimeMs,
        List<SearchResultItem> results) {
}