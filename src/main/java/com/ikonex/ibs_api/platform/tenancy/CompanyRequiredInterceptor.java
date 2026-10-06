package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Set;

/**
 * "All companies" is a read-only overview (blueprint D-08). A SYSADMIN who has not selected
 * a company may read everything, but a request that changes data is refused with code
 * {@code COMPANY_REQUIRED} unless the action is marked {@link PlatformWrite}. The dashboard
 * answers that code by asking which company the record belongs to.
 * <p>
 * Needed before row security: the database refuses a company record written under
 * platform scope, so such a write must never get that far.
 * </p>
 * {@code tenancy.company-required-writes}: {@code OFF} (no check), {@code LOG} (allowed and
 * logged as {@code COMPANY_REQUIRED … would-refuse}), {@code ENFORCE} (refused). Any other
 * value stops the application at startup.
 */
@Slf4j
@Component
public class CompanyRequiredInterceptor implements HandlerInterceptor {

    public static final String MODE_PROPERTY = "tenancy.company-required-writes";
    public static final String ERROR_COMPANY_REQUIRED = "COMPANY_REQUIRED";

    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final TenantBindingMode mode;

    public CompanyRequiredInterceptor(@Value("${" + MODE_PROPERTY + ":LOG}") String mode) {
        try {
            this.mode = TenantBindingMode.parse(mode);
        } catch (IllegalStateException ex) {
            throw new IllegalStateException("Invalid " + MODE_PROPERTY + "=" + mode + " (expected OFF, LOG or ENFORCE)");
        }
        log.info("[Tenancy] {}={}", MODE_PROPERTY, this.mode);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (mode == TenantBindingMode.OFF || READ_METHODS.contains(request.getMethod())
                || !(handler instanceof HandlerMethod action)) {
            return true;
        }
        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null || !SecurityUtils.isPlatformAdmin(caller)) {
            return true;    // everyone else is always bound to their own company
        }
        boolean companySelected = TenantContext.current()
                .map(binding -> binding.scope() == Scope.TENANT && binding.tenantId() != null)
                .orElse(false);
        if (companySelected || isPlatformWrite(action)) {
            return true;
        }
        if (mode == TenantBindingMode.LOG) {
            log.warn("COMPANY_REQUIRED would-refuse {} {} user={} handler={}", request.getMethod(),
                    TenantBindingMonitor.collapseIds(request.getRequestURI()), caller.getUsername(),
                    action.getShortLogMessage());
            return true;
        }
        log.info("COMPANY_REQUIRED refused {} {} user={}", request.getMethod(),
                TenantBindingMonitor.collapseIds(request.getRequestURI()), caller.getUsername());
        throw new CodedApiException(ERROR_COMPANY_REQUIRED,
                "Choose the company this record belongs to.", HttpStatus.BAD_REQUEST);
    }

    private static boolean isPlatformWrite(HandlerMethod action) {
        return AnnotatedElementUtils.hasAnnotation(action.getMethod(), PlatformWrite.class)
                || AnnotatedElementUtils.hasAnnotation(action.getBeanType(), PlatformWrite.class);
    }
}
