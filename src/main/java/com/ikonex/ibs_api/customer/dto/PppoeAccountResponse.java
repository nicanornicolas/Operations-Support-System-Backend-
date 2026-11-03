package com.ikonex.ibs_api.customer.dto;

import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PppoeAccountResponse {
    private UUID id;
    private UUID customerId;
    /** Number the customer pays the paybill to and renews with (e.g. BDK0069). */
    private String accountNumber;
    private String username;
    private UUID routerId;
    private Long networkDeviceId;
    private String routerIp;
    private String physicalLocation;
    private PppoeAccountStatus status;

    private String stationId;
    private String companyId;
}
