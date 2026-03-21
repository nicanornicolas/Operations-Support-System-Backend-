package com.ikonex.ibs_api.common.exception;

import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestControllerAdvice(basePackages = "com.ikonex.ibs_api")
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<?> handleValidationException(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .collect(Collectors.toMap(
                        e -> e.getField(),
                        e -> e.getDefaultMessage(),
                        (existing, duplicate) -> existing
                ));
        return ResponseFactory.error(HttpStatus.BAD_REQUEST, "Validation failed", fieldErrors);
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<?> handleApiException(ApiException ex) {
        return ResponseFactory.error(ex.getStatus(), ex.getMessage());
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<?> handleRuntimeException(RuntimeException ex) {
        String message = ex.getMessage() != null ? ex.getMessage() : "An unexpected error occurred";

        log.error("Runtime error: {}", message);

        // MikroTik / network device errors → 503 with full message
        if (message.contains("Cannot reach MikroTik")
                || message.contains("MikroTik")
                || message.contains("timeout")
                || message.contains("Connection refused")) {
            return ResponseFactory.error(HttpStatus.SERVICE_UNAVAILABLE, message);
        }

        // Not found errors → 404
        if (message.contains("not found") || message.contains("Not found")) {
            return ResponseFactory.error(HttpStatus.NOT_FOUND, message);
        }

        // Already exists / conflict → 409
        if (message.contains("already exists")) {
            return ResponseFactory.error(HttpStatus.CONFLICT, message);
        }

        // Bad input → 400
        if (message.contains("cannot be") || message.contains("invalid")
                || message.contains("MAC address") || message.contains("Cannot determine")) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, message);
        }

        // Everything else → 500 with actual message (not hidden)
        log.error("Unhandled runtime exception", ex);
        return ResponseFactory.error(HttpStatus.INTERNAL_SERVER_ERROR, message);
    }
}