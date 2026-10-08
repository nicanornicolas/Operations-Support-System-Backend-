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
    /** How many times the system tried to hand the message to the SMS provider. */
    private Integer attempts;
    /** What the provider answered, e.g. "Success" or "InsufficientBalance". */
    private String providerStatus;
    /** Why the message was not sent, when status is FAILED or EXPIRED. */
    private String failureReason;
}