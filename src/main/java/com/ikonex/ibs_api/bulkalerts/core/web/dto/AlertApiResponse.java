package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Response envelope, same shape as the rest of the IBS API (status, success,
 * message, data, timestamp) plus errorCode and errors for failures.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AlertApiResponse<T>(
        int status,
        boolean success,
        String message,
        T data,
        LocalDateTime timestamp,
        String errorCode,
        List<String> errors) {

    public static <T> AlertApiResponse<T> ok(String message, T data) {
        return new AlertApiResponse<>(200, true, message, data, LocalDateTime.now(), null, null);
    }

    public static <T> AlertApiResponse<T> created(String message, T data) {
        return new AlertApiResponse<>(201, true, message, data, LocalDateTime.now(), null, null);
    }

    public static <T> AlertApiResponse<T> error(int status, String code, String message, List<String> errors) {
        return new AlertApiResponse<>(status, false, message, null, LocalDateTime.now(), code,
                errors == null || errors.isEmpty() ? null : errors);
    }
}
