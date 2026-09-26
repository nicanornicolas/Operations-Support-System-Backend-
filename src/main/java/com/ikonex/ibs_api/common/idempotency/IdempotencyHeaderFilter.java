package com.ikonex.ibs_api.common.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.common.response.ApiResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * Early gate for endpoints that REQUIRE an {@code Idempotency-Key}: a missing or
 * malformed key is rejected with the standard {@code ApiResponse} envelope before
 * any work happens. The key itself is enforced (claim, body hash, replay) by
 * {@link IdempotencyCacheService} inside the service that owns the side effect.
 * <p>
 * Key format: 8 to 120 visible ASCII characters without spaces
 * ({@code [A-Za-z0-9._:-]}); a UUID v4 is the recommended value.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class IdempotencyHeaderFilter extends OncePerRequestFilter {

    public static final String HEADER = "Idempotency-Key";
    public static final String KEY_REQUIRED = "IDEMPOTENCY_KEY_REQUIRED";
    public static final String KEY_INVALID = "IDEMPOTENCY_KEY_INVALID";
    private static final String KEY_PATTERN = "[A-Za-z0-9._:\\-]{8,120}";
    private static final String TV_INITIATE_PATH = "/api/v1/tv/payments/initiate";

    private final ObjectMapper objectMapper;

    public static boolean isValidKey(String key) {
        return key != null && key.trim().matches(KEY_PATTERN);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if ("POST".equalsIgnoreCase(request.getMethod()) && TV_INITIATE_PATH.equals(request.getRequestURI())) {
            String key = request.getHeader(HEADER);
            if (key == null || key.isBlank()) {
                reject(response, KEY_REQUIRED, "Idempotency-Key header is required");
                return;
            }
            if (!isValidKey(key)) {
                reject(response, KEY_INVALID, "Idempotency-Key must be 8-120 characters of [A-Za-z0-9._:-]");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, String code, String detail) throws IOException {
        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ApiResponse<Map<String, String>> body = ApiResponse.<Map<String, String>>builder()
                .status(HttpServletResponse.SC_BAD_REQUEST)
                .success(false)
                .message(code)
                .data(Map.of("code", code, "detail", detail))
                .timestamp(LocalDateTime.now())
                .build();
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
