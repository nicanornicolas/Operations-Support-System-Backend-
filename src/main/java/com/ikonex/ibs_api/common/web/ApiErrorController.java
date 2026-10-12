package com.ikonex.ibs_api.common.web;

import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Replaces Spring Boot's /error body so errors raised outside a controller (unknown
 * path, method not allowed, filter failures) use the same ApiResponse envelope as
 * everything else. Only the status and a stable code are returned; exception text
 * stays in the server log, correlated by requestId.
 */
@PublicEndpoint("error page")
@RestController
public class ApiErrorController implements ErrorController {

    @RequestMapping("/error")
    public ResponseEntity<ApiResponse<Map<String, String>>> error(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        HttpStatus status = HttpStatus.resolve(code instanceof Integer i ? i : 500);
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String requestId = request.getAttribute(RequestIdFilter.MDC_KEY) instanceof String id
                ? id : RequestIdFilter.currentRequestId();
        return ResponseFactory.error(status, stableCode(status), Map.of("requestId", requestId));
    }

    static String stableCode(HttpStatus status) {
        return switch (status) {
            case NOT_FOUND -> "NOT_FOUND";
            case METHOD_NOT_ALLOWED -> "METHOD_NOT_ALLOWED";
            case UNSUPPORTED_MEDIA_TYPE -> "UNSUPPORTED_MEDIA_TYPE";
            case BAD_REQUEST -> "BAD_REQUEST";
            case UNAUTHORIZED -> "UNAUTHORIZED";
            case FORBIDDEN -> "FORBIDDEN";
            default -> status.is5xxServerError() ? "INTERNAL_ERROR" : status.name();
        };
    }
}
