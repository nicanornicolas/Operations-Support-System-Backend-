package com.ikonex.ibs_api.customer.hotspot.dto;

import lombok.Builder;
import lombok.Data;
import java.util.Map;

@Data
@Builder
public class ActiveUsersResponse {
    private int totalUsers;
    private Map<String, Integer> perVoucher;
}
