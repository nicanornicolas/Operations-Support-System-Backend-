package com.ikonex.ibs_api.paymentintegration.config;

import jakarta.annotation.PostConstruct;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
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
            "/api/v1/pppoe/payments/callback",
            "/api/v1/platform-fees/mpesa/callback",
            "/api/v1/payments/mpesa/c2b/validation",
            "/api/v1/payments/mpesa/c2b/confirmation"
    );

    /**
     * Optional replacement for the built-in Safaricom ranges: a comma-separated list of
     * single addresses and ranges ({@code 196.201.214.0/24}). Read from
     * {@code MPESA_CALLBACK_ALLOWED_IPS}. Leave it empty to use the built-in ranges.
     */
    @Value("${mpesa.callback.allowed-ips:}")
    private String allowedIpsConfig;

    // Shared secret that lets a callback bypass the source-IP allowlist. Mirrors
    // the "isIpValid || isTokenValid" decision in SecurityConfig so this filter
    // does not independently defeat the token-bypass feature.
    @Value("${mpesa.callback-auth-token:}")
    private String callbackAuthToken;

    // Official Safaricom Production IP Subnets (to be verified with Safaricom documentation)
    private static final List<String> SAFARICOM_RANGES = List.of(
            "196.201.214.0/24", "196.201.213.0/24", "196.201.212.0/24", "196.201.215.0/24", "41.86.0.0/24", "127.0.0.1"
    );

    private List<IpAddressMatcher> allowedSources = matchers(SAFARICOM_RANGES);

    /**
     * Builds the allow-list once and says which one is in force. An entry that is not an
     * address or a range is ignored and logged; a configured list with no usable entry
     * falls back to the Safaricom ranges, because an allow-list that matches nothing
     * turns every payment callback away.
     */
    @PostConstruct
    void loadAllowedSources() {
        List<String> configured = allowedIpsConfig == null ? List.of()
                : Arrays.stream(allowedIpsConfig.split(",")).map(String::trim).filter(e -> !e.isEmpty()).toList();
        List<IpAddressMatcher> fromConfig = matchers(configured);
        if (!fromConfig.isEmpty()) {
            allowedSources = fromConfig;
            log.info("M-Pesa callback sources: {} (from MPESA_CALLBACK_ALLOWED_IPS)", configured);
            return;
        }
        if (!configured.isEmpty()) {
            log.error("MPESA_CALLBACK_ALLOWED_IPS has no usable entry ({}); using the built-in Safaricom ranges", configured);
        }
        allowedSources = matchers(SAFARICOM_RANGES);
        log.info("M-Pesa callback sources: {} (built-in Safaricom ranges)", SAFARICOM_RANGES);
    }

    private static List<IpAddressMatcher> matchers(List<String> entries) {
        List<IpAddressMatcher> result = new ArrayList<>();
        for (String entry : entries) {
            try {
                result.add(new IpAddressMatcher(entry));
            } catch (IllegalArgumentException ex) {
                log.error("Ignoring M-Pesa callback source '{}': not an address or a range", entry);
            }
        }
        return result;
    }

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
        if (ip == null || ip.isBlank()) {
            return false;
        }
        try {
            String source = ip.trim();
            return allowedSources.stream().anyMatch(range -> range.matches(source));
        } catch (IllegalArgumentException ex) {
            return false;   // not an address at all
        }
    }

    private String getClientIp(HttpServletRequest request) {
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isEmpty()) {
            return xForwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
