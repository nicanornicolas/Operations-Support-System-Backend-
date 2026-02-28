package com.ikonex.ibs_api.common.response;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class ApiResponse<T> {

    private int status;
    private boolean success;
    private String message;
    private T data;
    private LocalDateTime timestamp;
}