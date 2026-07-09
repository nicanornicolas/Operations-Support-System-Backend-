package com.ikonex.ibs_api.networkdevice.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceActivityItem {
    private LocalDateTime timestamp;
    private String type;
    private String description;
}
