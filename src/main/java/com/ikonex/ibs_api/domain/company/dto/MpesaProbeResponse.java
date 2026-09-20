package com.ikonex.ibs_api.domain.company.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Value;

@Value
@Builder
@AllArgsConstructor
public class MpesaProbeResponse {
    private final boolean ok;
    private final String message;
    private final long latencyMs;
}
