package com.ikonex.ibs_api.customer.dto;
import lombok.Data;
import java.util.UUID;

@Data
public class PppoeAccountRequest {
    private UUID customerId;
    private String username;
    private String password;
    private UUID routerId;
}
