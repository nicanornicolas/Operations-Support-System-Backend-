package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDate;

@Data
@Builder
public class ActivityHeatmapPoint {
    private LocalDate date;
    private Long uploadBytes;
    private Long downloadBytes;
    private Long totalBytes;
    private Integer activityLevel;
}