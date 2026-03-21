package com.ikonex.ibs_api.networkdevice.exception;

import com.ikonex.ibs_api.common.response.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.LocalDateTime;

/**
 * Catches MikroTik-specific exceptions and returns clean API responses
 * instead of 500 Internal Server Errors when a device is offline.
 */
@RestControllerAdvice(basePackages = "com.ikonex.ibs_api.networkdevice")
public class NetworkDeviceExceptionHandler {

    // ── Device is offline / unreachable ───────────────────────────────────

    @ExceptionHandler(DeviceOfflineException.class)
    public ResponseEntity<ApiResponse<Void>> handleDeviceOffline(DeviceOfflineException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.<Void>builder()
                        .status(503)
                        .success(false)
                        .message(ex.getMessage())
                        .data(null)
                        .timestamp(LocalDateTime.now())
                        .build());
    }

    // ── General connection failure (timeout, refused, wrong credentials) ──

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ApiResponse<Void>> handleRuntimeException(RuntimeException ex) {
        String message = ex.getMessage() != null ? ex.getMessage() : "An unexpected error occurred";

        // Connection-related errors → 503
        if (message.contains("connect") || message.contains("Connection")
                || message.contains("timeout") || message.contains("refused")
                || message.contains("MikroTik")) {

            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.<Void>builder()
                            .status(503)
                            .success(false)
                            .message("Could not reach device: " + message)
                            .data(null)
                            .timestamp(LocalDateTime.now())
                            .build());
        }

        
        if (message.contains("not found") || message.contains("Device not found")) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.<Void>builder()
                            .status(404)
                            .success(false)
                            .message(message)
                            .data(null)
                            .timestamp(LocalDateTime.now())
                            .build());
        }

        // Everything else → 400
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.<Void>builder()
                        .status(400)
                        .success(false)
                        .message(message)
                        .data(null)
                        .timestamp(LocalDateTime.now())
                        .build());
    }
}