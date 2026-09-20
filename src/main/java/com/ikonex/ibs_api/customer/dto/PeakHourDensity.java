package com.ikonex.ibs_api.customer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PeakHourDensity {
    /** ISO day of week: 1 = Monday … 7 = Sunday. Client shifts to a 0 = Sunday grid. */
    private int dayOfWeek;
    private int hourOfDay;
    private long totalBytes;
    private long sessionCount;
    /** 0–4 tier against the busiest cell; reuses the 5-level heatmap color ladder. */
    private int intensity;
}