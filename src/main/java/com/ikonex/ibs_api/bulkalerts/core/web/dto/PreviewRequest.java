package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import java.util.Map;

/**
 * @param sampleVariables placeholder values to preview with. When omitted, a
 *                        campaign previews against its first audience member and
 *                        other alerts show "[placeholder]" markers.
 */
public record PreviewRequest(Map<String, String> sampleVariables) {
}
