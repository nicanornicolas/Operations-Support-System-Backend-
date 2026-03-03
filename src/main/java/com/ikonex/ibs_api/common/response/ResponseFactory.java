package com.ikonex.ibs_api.common.response;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.Map;

public class ResponseFactory {

    private ResponseFactory() {}

    public static <T> ResponseEntity<ApiResponse<T>> success(String message, T data) {
        return build(HttpStatus.OK, true, message, data);
    }

    public static <T> ResponseEntity<ApiResponse<T>> created(String message, T data) {
        return build(HttpStatus.CREATED, true, message, data);
    }

    public static <T> ResponseEntity<ApiResponse<T>> error(HttpStatus status, String message) {
        return build(status, false, message, null);
    }


    public static ResponseEntity<ApiResponse<Map<String, String>>> error(
            HttpStatus status, String message, Map<String, String> fieldErrors) {
        return build(status, false, message, fieldErrors);
    }

    private static <T> ResponseEntity<ApiResponse<T>> build(
            HttpStatus status,
            boolean success,
            String message,
            T data) {
        return ResponseEntity.status(status)
                .body(
                        ApiResponse.<T>builder()
                                .status(status.value())
                                .success(success)
                                .message(message)
                                .data(data)
                                .timestamp(LocalDateTime.now())
                                .build()
                );
    }
}