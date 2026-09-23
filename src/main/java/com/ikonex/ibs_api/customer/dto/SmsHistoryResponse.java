package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class SmsHistoryResponse {
    private Long id;
    private String phoneNumber;
    private String direction;
    private String templateCode;
    private String content;
    private String status;
    private LocalDateTime sentAt;
}