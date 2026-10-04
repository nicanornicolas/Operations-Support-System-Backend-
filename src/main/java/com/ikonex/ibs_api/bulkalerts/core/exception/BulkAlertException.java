package com.ikonex.ibs_api.bulkalerts.core.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

import java.util.List;

/**
 * The only exception the module throws on purpose. Carries an HTTP status, a
 * stable machine-readable code for the frontend, a human message, and optional
 * field-level details. Handled by BulkAlertExceptionHandler.
 */
@Getter
public class BulkAlertException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final List<String> details;

    public BulkAlertException(HttpStatus status, String code, String message, List<String> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details == null ? List.of() : List.copyOf(details);
    }

    public static BulkAlertException notFound(String what, Object id) {
        return new BulkAlertException(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " " + id + " was not found.", null);
    }

    public static BulkAlertException badRequest(String message) {
        return new BulkAlertException(HttpStatus.BAD_REQUEST, "BAD_REQUEST", message, null);
    }

    public static BulkAlertException validation(List<String> problems) {
        String summary = problems.size() == 1 ? problems.get(0) : problems.size() + " problems need fixing.";
        return new BulkAlertException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", summary, problems);
    }

    public static BulkAlertException forbidden(String message) {
        return new BulkAlertException(HttpStatus.FORBIDDEN, "FORBIDDEN", message, null);
    }

    public static BulkAlertException conflict(String message) {
        return new BulkAlertException(HttpStatus.CONFLICT, "CONFLICT", message, null);
    }

    public static BulkAlertException unavailable(String code, String message) {
        return new BulkAlertException(HttpStatus.SERVICE_UNAVAILABLE, code, message, null);
    }
}
