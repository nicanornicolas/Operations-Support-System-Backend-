package com.ikonex.ibs_api.customer.dto;

import com.ikonex.ibs_api.customer.enums.CustomerDeviceStatus;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomerDeviceResponse {
    private Long idxno;
    private Long customerIdxno;
    private String macAddress;
    private String deviceName;
    private CustomerDeviceStatus status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Boolean locallyAdministeredMac;
    private String macWarning;
}
