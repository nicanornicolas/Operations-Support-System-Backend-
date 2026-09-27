package com.ikonex.ibs_api.common.idempotency;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

/**
 * @deprecated Superseded by {@link IdempotencyCacheService#claim}, which binds the
 * key to the canonical request body and claims it atomically before the side
 * effect. No longer registered for any path (see StepUpWebMvcConfigurer); kept only
 * until the file can be removed. Do not register it again: it hashes only
 * key+principal+endpoint, so a reused key with a different body would replay.
 */
@Deprecated(forRemoval = true)
@Component
@RequiredArgsConstructor
public class IdempotencyInterceptor implements HandlerInterceptor {

    public static final String KEY_ATTR = "ibs.idempotency.key";
    public static final String PRINCIPAL_ATTR = "ibs.idempotency.principal";
    public static final String ENDPOINT_ATTR = "ibs.idempotency.endpoint";
    public static final String REQUEST_HASH_ATTR = "ibs.idempotency.requestHash";

    private static final String TV_INITIATE_PATH = "/api/v1/tv/payments/initiate";

    private final IdempotencyCacheService cacheService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (!"POST".equalsIgnoreCase(request.getMethod()) || !TV_INITIATE_PATH.equals(request.getRequestURI())) {
            return true;
        }
        String key = request.getHeader("Idempotency-Key");
        if (key == null || key.isBlank()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"success\":false,\"message\":\"Idempotency-Key header is required\"}");
            return false;
        }
        String principal = principalName();
        String endpoint = request.getMethod() + " " + request.getRequestURI();
        var cached = cacheService.find(key.trim(), principal, endpoint);
        if (cached.isPresent()) {
            response.setStatus(cached.get().status());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(cached.get().body());
            return false;
        }
        request.setAttribute(KEY_ATTR, key.trim());
        request.setAttribute(PRINCIPAL_ATTR, principal);
        request.setAttribute(ENDPOINT_ATTR, endpoint);
        request.setAttribute(REQUEST_HASH_ATTR, cacheService.hash(key.trim() + ":" + principal + ":" + endpoint));
        return true;
    }

    private String principalName() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return "anonymous";
        }
        return authentication.getName();
    }
}
