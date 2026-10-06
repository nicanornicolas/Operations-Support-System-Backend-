package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.platform.tenancy.TenantBindingResolver;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.security.SecurityUtils;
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
 * Binds the caller's company to the request (tenancy R2) and carries the R-02 SYSADMIN
 * tenant-context switch.
 * <p>
 * Every signed-in caller gets one {@link TenantContext} binding for the duration of the
 * request: staff and customers their own company, investors their investor scope,
 * SYSADMIN the platform scope. For SYSADMIN only, {@code X-Company-Context} (header) or
 * {@code ibs_company_context} (cookie) narrows the request to one company; {@code ALL} or
 * an absent value means "union across companies" (the historical SYSADMIN default). A
 * company that does not exist is refused (400) and every change of selection is written
 * to the platform audit log.
 * Non-sysadmin principals can never switch context — an attempt is logged and ignored.
 * Anonymous requests (hotspot portal, payment callbacks) get no binding.
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CompanyContextFilter extends OncePerRequestFilter {

    public static final String HEADER_COMPANY_CONTEXT = "X-Company-Context";
    public static final String COOKIE_COMPANY_CONTEXT = "ibs_company_context";
    /** Error code of the 400 sent for a selected company that does not exist; the dashboard resets its selection on it. */
    public static final String ERROR_UNKNOWN_COMPANY = "UNKNOWN_COMPANY_CONTEXT";

    private final TenantBindingResolver bindingResolver;
    private final CompanyContextSwitchLog switchLog;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        try {
            boolean sysadmin = SecurityUtils.isPlatformAdmin(principal);
            if (principal != null && !sysadmin) {
                String attempted = request.getHeader(HEADER_COMPANY_CONTEXT);
                if (attempted != null && !attempted.isBlank() && !"ALL".equalsIgnoreCase(attempted)) {
                    log.warn("Ignoring {}={} for non-sysadmin user {} — context switch is SYSADMIN-only.",
                            HEADER_COMPANY_CONTEXT, attempted, principal.getUsername());
                }
            }
            String requested = sysadmin ? resolveRequestedCompany(request) : null;
            TenantContext.Binding binding = bindingResolver.resolve(principal, requested);
            if (sysadmin && binding.scope() == TenantContext.Scope.TENANT && binding.tenantId() == null) {
                // a company that does not exist is refused, never treated as "no company"
                log.warn("Refusing unknown {}={} for {}", HEADER_COMPANY_CONTEXT, requested, principal.getUsername());
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                response.setContentType("application/json");
                response.getWriter().write(
                        "{\"success\":false,\"code\":\"" + ERROR_UNKNOWN_COMPANY + "\",\"message\":\"Unknown company selected.\"}");
                return;
            }
            TenantContext.bind(binding);
            if (sysadmin) {
                switchLog.record(principal.getUsername(), binding.legacyCompanyCode(), request.getRequestURI());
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