package com.ikonex.ibs_api.paymentintegration.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

@Component
@Slf4j
public class MpesaCallbackIpFilter extends OncePerRequestFilter {

    private static final Set<String> CALLBACK_PATHS = Set.of(
            "/api/payments/mpesa/callback",
            "/api/v1/payments/mpesa/callback",
            "/api/v1/hotspot/payment/callback",
            "/api/v1/pppoe/payments/callback"
    );

    @Value("${mpesa.callback.allowed-ips:}")
    private String allowedIpsConfig;

    // Shared secret that lets a callback bypass the source-IP allowlist. Mirrors
    // the "isIpValid || isTokenValid" decision in SecurityConfig so this filter
    // does not independently defeat the token-bypass feature.
    @Value("${mpesa.callback-auth-token:}")
    private String callbackAuthToken;

    // Official Safaricom Production IP Subnets (to be verified with Safaricom documentation)
    private static final List<String> SAFARICOM_IP_PREFIXES = Arrays.asList(
            "196.201.214.", "196.201.213.", "196.201.212.", "196.201.215.", "41.86.0.", "127.0.0.1"
    );

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String path = request.getRequestURI();

        if (CALLBACK_PATHS.contains(path)) {
            String clientIp = getClientIp(request);

            if (!isSafaricomIp(clientIp) && !hasValidCallbackToken(request)) {
                log.warn("UNAUTHORIZED CALLBACK ATTEMPT: Blocked IP {} on path {}", clientIp, path);
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "Unauthorized M-Pesa Callback Source IP");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private boolean hasValidCallbackToken(HttpServletRequest request) {
        if (callbackAuthToken == null || callbackAuthToken.isEmpty()) {
            return false;
        }
        return callbackAuthToken.equals(request.getHeader("X-Callback-Auth-Token"));
    }

    private boolean isSafaricomIp(String ip) {
        if (allowedIpsConfig == null || allowedIpsConfig.trim().isEmpty()) {
            // Default: Match Safaricom Subnets or localhost
            return SAFARICOM_IP_PREFIXES.stream().anyMatch(ip::startsWith);
        }
        List<String> explicitIps = Arrays.asList(allowedIpsConfig.split(","));
        return explicitIps.contains(ip.trim());
    }

    private String getClientIp(HttpServletRequest request) {
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isEmpty()) {
            return xForwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
