package com.ikonex.ibs_api.common.exception;

import org.springframework.http.HttpStatus;

/**
 * An {@link ApiException} that also carries a stable, machine-readable error code.
 * <p>
 * Wire shape (see {@link CodedApiExceptionHandler}):
 * <pre>
 * {
 *   "status": 422, "success": false,
 *   "message": "Package 12 is a TV package and cannot be sold as HOTSPOT",
 *   "data": { "code": "PACKAGE_NOT_SELLABLE_FOR_PRODUCT", "requestId": "..." },
 *   "timestamp": "2026-09-26T07:00:00Z"
 * }
 * </pre>
 * The frontend branches on {@code data.code}; {@code message} is display text and
 * may change wording at any time.
 */
public class CodedApiException extends ApiException {

    private final String code;
    private final java.util.Map<String, String> details;

    public CodedApiException(String code, String message, HttpStatus status) {
        this(code, message, status, java.util.Map.of());
    }

    /** {@code details} are added next to {@code code} in {@code data} (e.g. serverUnitPrice). */
    public CodedApiException(String code, String message, HttpStatus status, java.util.Map<String, String> details) {
        super(message, status);
        this.code = code;
        this.details = details == null ? java.util.Map.of() : java.util.Map.copyOf(details);
    }

    public java.util.Map<String, String> getDetails() {
        return details;
    }

    public String getCode() {
        return code;
    }
}
