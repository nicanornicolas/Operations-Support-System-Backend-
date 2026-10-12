package com.ikonex.ibs_api.common.exception;

import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.common.web.RequestIdFilter;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestControllerAdvice(basePackages = "com.ikonex.ibs_api")
public class GlobalExceptionHandler {

    /** Stable error codes for failures whose details must never reach the browser. */
    public static final String DATA_SOURCE_UNAVAILABLE = "DATA_SOURCE_UNAVAILABLE";
    public static final String DATA_CONFLICT = "DATA_CONFLICT";
    /** A value was too long for its column (SQLSTATE 22001): the input is wrong, not in conflict. */
    public static final String DATA_TOO_LONG = "DATA_TOO_LONG";
    /** A value the column cannot hold: bad number or date, out of range. */
    public static final String DATA_INVALID = "DATA_INVALID";
    /** 22003 numeric out of range, 22007/22008 bad date or time, 22P02 bad text for the type. Other class 22 states can be server bugs, so they stay conflicts. */
    private static final java.util.Set<String> INVALID_INPUT_SQLSTATES = java.util.Set.of("22003", "22007", "22008", "22P02");
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    public static final String UPSTREAM_UNAVAILABLE = "UPSTREAM_UNAVAILABLE";

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<?> handleMaxUploadSizeExceeded(MaxUploadSizeExceededException ex) {
        log.error("File upload size limit exceeded: {}", ex.getMessage());
        return ResponseFactory.error(HttpStatus.BAD_REQUEST, "File size exceeds the maximum allowed upload limit (50MB)");
    }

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
        Map<String, String> errorsWithRequestId = new java.util.LinkedHashMap<>(fieldErrors);
        errorsWithRequestId.put("requestId", RequestIdFilter.currentRequestId());
        return ResponseFactory.error(HttpStatus.BAD_REQUEST, "Validation failed", errorsWithRequestId);
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<?> handleApiException(ApiException ex) {
        return ResponseFactory.error(ex.getStatus(), ex.getMessage());
    }

    /**
     * Covers both method-security denials (AuthorizationDeniedException is a
     * subclass) and tenant-scope denials thrown by ScopedQueryService, which used
     * to fall through to the RuntimeException handler and surface as HTTP 500.
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<?> handleAccessDenied(AccessDeniedException ex) {
        String requestId = RequestIdFilter.currentRequestId();
        return ResponseFactory.error(HttpStatus.FORBIDDEN, "Access Denied",
                Map.of("code", "ACCESS_DENIED", "requestId", requestId));
    }

    /**
     * A write the data rejected (unique, foreign key, check, not null). The request is
     * wrong or raced another one, so retrying the same request cannot succeed: 409,
     * never the retryable 503 below. A value the column cannot hold (SQLSTATE 22001 too long, or an
     * unparseable number or date) is the caller's input, so it is a 400 with its own code. Constraint details stay in the server log.
     */
    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<?> handleDataIntegrity(org.springframework.dao.DataIntegrityViolationException ex) {
        String dbMessage = String.valueOf(ex.getMostSpecificCause().getMessage());
        java.util.regex.Matcher login = java.util.regex.Pattern.compile("(LOGIN_[A-Z]+): ([^\\r\\n]+)").matcher(dbMessage);
        if (login.find()) {
            HttpStatus status = "LOGIN_DOMAIN".equals(login.group(1)) ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
            return ResponseFactory.error(status, login.group(2).trim(),
                    Map.of("code", login.group(1), "requestId", String.valueOf(RequestIdFilter.currentRequestId())));
        }
        String requestId = RequestIdFilter.currentRequestId();
        String sqlState = sqlStateOf(ex);
        log.warn("Data integrity violation requestId={} sqlState={}: {}", requestId, sqlState,
                ex.getMostSpecificCause().getMessage());
        if ("22001".equals(sqlState)) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, DATA_TOO_LONG, Map.of("requestId", requestId));
        }
        if (sqlState != null && INVALID_INPUT_SQLSTATES.contains(sqlState)) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, DATA_INVALID, Map.of("requestId", requestId));
        }
        return ResponseFactory.error(HttpStatus.CONFLICT, DATA_CONFLICT, Map.of("requestId", requestId));
    }

    /** SQLSTATE of the database error behind {@code ex}, or null when there is none. */
    static String sqlStateOf(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof java.sql.SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    /**
     * Database failures carry SQL text, table names and sometimes bound values in
     * their message. Log everything server side under the request id, send the
     * browser only a stable code and the id.
     */
    @ExceptionHandler({DataAccessException.class, org.springframework.transaction.CannotCreateTransactionException.class})
    public ResponseEntity<?> handleDataAccess(Exception ex) {
        String requestId = RequestIdFilter.currentRequestId();
        log.error("Data access failure requestId={}", requestId, ex);
        return ResponseFactory.error(HttpStatus.SERVICE_UNAVAILABLE, DATA_SOURCE_UNAVAILABLE,
                Map.of("requestId", requestId));
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<?> handleRuntimeException(RuntimeException ex) {
        String message = ex.getMessage() != null ? ex.getMessage() : "An unexpected error occurred";

        log.error("Runtime error: {}", message);


        if (message.contains("Cannot reach MikroTik")
                || message.contains("MikroTik")
                || message.contains("timeout")
                || message.contains("Connection refused")) {
            // These come from I/O libraries and carry router hosts/ports; keep them in the log.
            String requestId = RequestIdFilter.currentRequestId();
            log.error("Upstream unavailable requestId={}", requestId, ex);
            return ResponseFactory.error(HttpStatus.SERVICE_UNAVAILABLE, UPSTREAM_UNAVAILABLE,
                    Map.of("requestId", requestId));
        }

        if (message.contains("not found") || message.contains("Not found")) {
            return ResponseFactory.error(HttpStatus.NOT_FOUND, message);
        }

        if (message.contains("already exists")) {
            return ResponseFactory.error(HttpStatus.CONFLICT, message);
        }


        if (message.contains("cannot be") || message.contains("invalid")
                || message.contains("MAC address") || message.contains("Cannot determine")) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, message);
        }

        // Unclassified: the message is not known to be safe for the browser (it can
        // be a driver, JSON or NPE message). Log it in full, return only a code.
        String requestId = RequestIdFilter.currentRequestId();
        log.error("Unhandled runtime exception requestId={}", requestId, ex);
        return ResponseFactory.error(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR,
                Map.of("requestId", requestId));
    }
}
