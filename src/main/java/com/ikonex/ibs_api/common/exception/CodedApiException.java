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

    public CodedApiException(String code, String message, HttpStatus status) {
        super(message, status);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
