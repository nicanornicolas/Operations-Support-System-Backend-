package com.ikonex.ibs_api.tickets.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TicketMetricsResponse {
    private long totalOpen;
    private long inProgress;
    private long resolved;
    private long escalated;
    private long breachedSla;
}
