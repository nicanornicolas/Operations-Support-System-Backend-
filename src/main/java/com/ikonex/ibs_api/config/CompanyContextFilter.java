package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * R-02: SYSADMIN tenant-context switch.
 * <p>
 * Reads {@code X-Company-Context} (header) or {@code ibs_company_context} (cookie)
 * and, for SYSADMIN principals only, sets {@link TenantContext} for the duration of
 * the request. A value of {@code ALL} or an absent value means "union across
 * companies" (the historical SYSADMIN default). Non-sysadmin principals can never
 * switch context — an attempt is logged and ignored.
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CompanyContextFilter extends OncePerRequestFilter {

    public static final String HEADER_COMPANY_CONTEXT = "X-Company-Context";
    public static final String COOKIE_COMPANY_CONTEXT = "ibs_company_context";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        try {
            if (principal != null && SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(principal.getRole())) {
                String code = resolveRequestedCompany(request);
                if (code != null && !code.isBlank() && !"ALL".equalsIgnoreCase(code)) {
                    TenantContext.setCompanyCode(code);
                } else {
                    TenantContext.clear();
                }
            } else {
                if (principal != null) {
                    String attempted = request.getHeader(HEADER_COMPANY_CONTEXT);
                    if (attempted != null && !attempted.isBlank() && !"ALL".equalsIgnoreCase(attempted)) {
                        log.warn("Ignoring {}={} for non-sysadmin user {} — context switch is SYSADMIN-only.",
                                HEADER_COMPANY_CONTEXT, attempted, principal.getUsername());
                    }
                }
                TenantContext.clear();
            }
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private String resolveRequestedCompany(HttpServletRequest request) {
        String header = request.getHeader(HEADER_COMPANY_CONTEXT);
        if (header != null && !header.isBlank()) {
            return header.trim();
        }
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (COOKIE_COMPANY_CONTEXT.equals(cookie.getName())
                        && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                    return cookie.getValue().trim();
                }
            }
        }
        return null;
    }
}