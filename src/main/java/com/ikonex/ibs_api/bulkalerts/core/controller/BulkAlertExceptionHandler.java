package com.ikonex.ibs_api.bulkalerts.core.controller;

import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.AlertApiResponse;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Error handling for the bulk alerts API only (scoped by package, highest
 * precedence), so it never changes how the rest of IBS reports errors.
 * Every error returns the standard envelope with a stable errorCode, a message
 * a user can act on, and field-level details where relevant. Unexpected errors
 * return a reference id that matches the server log, never a stack trace.
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = "com.ikonex.ibs_api.bulkalerts")
public class BulkAlertExceptionHandler {

    /** Database constraint names mapped to messages a user understands. */
    private static final Map<String, String> CONSTRAINT_MESSAGES = Map.of(
            "uq_bas_default_per_channel", "This company already has a default setup for that channel. Mark the other one as not default first.",
            "uq_bam_active_trigger", "Another alert is already active for this trigger. Pause it first.",
            "uq_bal_idempotency", "This alert has already been sent for this event.",
            "uq_bao", "This recipient has already opted out.",
            "bulk_alert_main_alert_type_code_fkey", "Unknown alert type.",
            "bulk_alert_main_alert_no_key", "Alert number collision; please try again.");

    @ExceptionHandler(BulkAlertException.class)
    public ResponseEntity<AlertApiResponse<Void>> onBulkAlert(BulkAlertException e) {
        if (e.getStatus().is5xxServerError()) {
            log.error("[BulkAlerts] {}: {}", e.getCode(), e.getMessage());
        } else {
            log.debug("[BulkAlerts] {} {}: {} {}", e.getStatus().value(), e.getCode(), e.getMessage(), e.getDetails());
        }
        return respond(e.getStatus(), e.getCode(), e.getMessage(), e.getDetails());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<AlertApiResponse<Void>> onInvalidBody(MethodArgumentNotValidException e) {
        List<String> errors = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .toList();
        String message = errors.size() == 1 ? errors.get(0) : errors.size() + " fields are invalid.";
        return respond(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message, errors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<AlertApiResponse<Void>> onConstraintViolation(ConstraintViolationException e) {
        List<String> errors = e.getConstraintViolations().stream()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .toList();
        return respond(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "The request has invalid values.", errors);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<AlertApiResponse<Void>> onUnreadableBody(HttpMessageNotReadableException e) {
        Throwable cause = e.getCause();
        if (cause instanceof InvalidFormatException ife && ife.getTargetType() != null && ife.getTargetType().isEnum()) {
            String field = fieldPath(ife);
            String allowed = Arrays.toString(ife.getTargetType().getEnumConstants());
            return respond(HttpStatus.BAD_REQUEST, "INVALID_VALUE",
                    "'" + ife.getValue() + "' is not a valid " + field + ". Allowed: " + allowed, null);
        }
        if (cause instanceof MismatchedInputException mie) {
            return respond(HttpStatus.BAD_REQUEST, "INVALID_VALUE", "Invalid value for " + fieldPath(mie) + ".", null);
        }
        return respond(HttpStatus.BAD_REQUEST, "MALFORMED_JSON", "The request body is missing or is not valid JSON.", null);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<AlertApiResponse<Void>> onTypeMismatch(MethodArgumentTypeMismatchException e) {
        String allowed = e.getRequiredType() != null && e.getRequiredType().isEnum()
                ? " Allowed: " + Arrays.toString(e.getRequiredType().getEnumConstants()) : "";
        return respond(HttpStatus.BAD_REQUEST, "INVALID_VALUE",
                "'" + e.getValue() + "' is not a valid value for " + e.getName() + "." + allowed, null);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<AlertApiResponse<Void>> onMissingParameter(MissingServletRequestParameterException e) {
        return respond(HttpStatus.BAD_REQUEST, "MISSING_PARAMETER", "Parameter '" + e.getParameterName() + "' is required.", null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<AlertApiResponse<Void>> onAccessDenied(AccessDeniedException e) {
        return respond(HttpStatus.FORBIDDEN, "FORBIDDEN", "You do not have permission to do this.", null);
    }

    /** Safety net for races the services could not pre-check (two admins saving at once). */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<AlertApiResponse<Void>> onDataConflict(DataIntegrityViolationException e) {
        String detail = String.valueOf(e.getMostSpecificCause().getMessage());
        String message = CONSTRAINT_MESSAGES.entrySet().stream()
                .filter(entry -> detail.contains(entry.getKey()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(detail.contains("check constraint")
                        ? "A value is not allowed. Check the fields and try again."
                        : "The change conflicts with existing data.");
        log.warn("[BulkAlerts] Data conflict: {}", detail);
        return respond(HttpStatus.CONFLICT, "CONFLICT", message, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<AlertApiResponse<Void>> onUnexpected(Exception e) {
        String reference = UUID.randomUUID().toString().substring(0, 8);
        log.error("[BulkAlerts] Unexpected error (ref {})", reference, e);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "Something went wrong. Reference: " + reference, null);
    }

    private static ResponseEntity<AlertApiResponse<Void>> respond(HttpStatus status, String code, String message, List<String> errors) {
        return ResponseEntity.status(status).body(AlertApiResponse.error(status.value(), code, message, errors));
    }

    private static String fieldPath(MismatchedInputException e) {
        String path = e.getPath().stream()
                .map(ref -> ref.getFieldName() != null ? ref.getFieldName() : "[" + ref.getIndex() + "]")
                .reduce((a, b) -> a + "." + b)
                .orElse("value");
        return path.isBlank() ? "value" : path;
    }
}
