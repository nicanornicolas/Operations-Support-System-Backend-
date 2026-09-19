package com.ikonex.ibs_api.networkdiscovery.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class RouterActionResponse {

    private Long routerId;

    private String routerName;

    private String ipAddress;

    private String action;

    private String nodeStatus;

    private String executionStatus;

    private String message;

    private String error;

    private java.util.Map<String, Object> details;

    private LocalDateTime timestamp;
}