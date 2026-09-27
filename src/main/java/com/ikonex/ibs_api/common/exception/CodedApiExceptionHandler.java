package com.ikonex.ibs_api.common.exception;

import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.common.web.RequestIdFilter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Renders {@link CodedApiException} with its stable code in {@code data.code}.
 * <p>
 * Ordered ahead of {@link GlobalExceptionHandler}: Spring picks the first advice
 * that has any handler for the exception, and GlobalExceptionHandler's
 * {@code ApiException} handler would otherwise swallow the code.
 */
@RestControllerAdvice(basePackages = "com.ikonex.ibs_api")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CodedApiExceptionHandler {

    @ExceptionHandler(CodedApiException.class)
    public ResponseEntity<?> handleCoded(CodedApiException ex) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("code", ex.getCode());
        ex.getDetails().forEach(data::putIfAbsent);
        String requestId = RequestIdFilter.currentRequestId();
        if (requestId != null) {
            data.put("requestId", requestId);
        }
        return ResponseFactory.error(ex.getStatus(), ex.getMessage(), data);
    }
}
