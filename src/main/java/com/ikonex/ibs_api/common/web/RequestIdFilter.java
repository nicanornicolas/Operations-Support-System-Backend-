package com.ikonex.ibs_api.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Assigns every request a correlation id before anything else runs (including
 * Spring Security), so a failed request can be located in the server log from
 * the id the client received. The id is:
 * <ul>
 *   <li>taken from an inbound {@code X-Request-Id} when it is a short, safe token
 *       (so a gateway/frontend id is preserved end to end), otherwise generated;</li>
 *   <li>put in the SLF4J MDC as {@code requestId} (printed by logback-spring.xml);</li>
 *   <li>echoed in the {@code X-Request-Id} response header;</li>
 *   <li>included in the body of sanitized error envelopes (see GlobalExceptionHandler).</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";

    // Inbound ids are echoed into logs and headers, so only accept a conservative
    // token shape: no whitespace, no CR/LF (log/header injection), bounded length.
    private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9._-]{8,64}$");

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String requestId = resolve(request.getHeader(HEADER));
        MDC.put(MDC_KEY, requestId);
        request.setAttribute(MDC_KEY, requestId);
        response.setHeader(HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    static String resolve(String inbound) {
        if (inbound != null && SAFE_ID.matcher(inbound).matches()) {
            return inbound;
        }
        return UUID.randomUUID().toString();
    }

    /** The current request's id, or a fresh one when called outside a request. */
    public static String currentRequestId() {
        String id = MDC.get(MDC_KEY);
        return id != null ? id : UUID.randomUUID().toString();
    }
}
