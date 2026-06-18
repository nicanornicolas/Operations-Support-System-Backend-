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
    private String username;
    private UUID routerId;
    private PppoeAccountStatus status;
}
