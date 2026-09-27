package com.ikonex.ibs_api.tv.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Server-side client IP, with the app's existing trusted-proxy convention
 * ({@code server.trusted-proxy-count}, same rule as SecurityConfig#getClientIp):
 * X-Forwarded-For is honoured only for the hops added by our own proxies; the
 * client-controlled left part of the header is never trusted. Never read from the
 * request body.
 */
@Component
public class TvClientIpResolver {

    private final int trustedProxyCount;

    public TvClientIpResolver(@Value("${server.trusted-proxy-count:1}") int trustedProxyCount) {
        this.trustedProxyCount = trustedProxyCount > 0 ? trustedProxyCount : 1;
    }

    public String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String[] parts = xff.split(",");
            int n = parts.length;
            if (n > trustedProxyCount) {
                return parts[n - trustedProxyCount - 1].trim();
            }
        }
        return request.getRemoteAddr();
    }
}
