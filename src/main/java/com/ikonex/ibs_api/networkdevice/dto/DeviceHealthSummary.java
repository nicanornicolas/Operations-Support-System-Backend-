package com.ikonex.ibs_api.networkdevice.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceHealthSummary {
    private long totalDevices;
    private long activeDevices;
    private long onlineDevices;
    private long offlineDevices;
    private long mikrotikDevices;
    private long ciscoDevices;
    private long ubiquitiDevices;
    private long otherDevices;
}
