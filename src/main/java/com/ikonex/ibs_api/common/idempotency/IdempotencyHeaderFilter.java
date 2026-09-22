package com.ikonex.ibs_api.common.idempotency;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class IdempotencyHeaderFilter extends OncePerRequestFilter {
    private static final String TV_INITIATE_PATH = "/api/v1/tv/payments/initiate";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if ("POST".equalsIgnoreCase(request.getMethod()) && TV_INITIATE_PATH.equals(request.getRequestURI())) {
            String key = request.getHeader("Idempotency-Key");
            if (key == null || key.isBlank()) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.getWriter().write("{\"success\":false,\"message\":\"Idempotency-Key header is required\"}");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }
}
