package com.ikonex.ibs_api.security.permission;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MVC-level catalog gate. Runs before method-security advice, so in {@code ENFORCE} a
 * permission denial precedes {@code @PreAuthorize}; the existing role gate stays as
 * defence in depth. {@code SHADOW} logs and allows; {@code OFF} does nothing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PermissionRequestInterceptor implements HandlerInterceptor {

    private final PermissionService permissionService;
    private final RbacProperties rbacProperties;
    private final ObjectMapper objectMapper;
    private final PermissionShadowRecorder shadowRecorder;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        if (request.getDispatcherType() == DispatcherType.ERROR) {
            return true;
        }
        String path = request.getRequestURI();
        if (isInfrastructure(path)) {
            return true;
        }

        RbacProperties.Enforcement mode = rbacProperties.enforcement();
        if (mode == RbacProperties.Enforcement.OFF) {
            return true;
        }
        if (findAnnotation(handlerMethod, PublicEndpoint.class) != null) {
            return true;
        }

        RequiresPermission requires = findAnnotation(handlerMethod, RequiresPermission.class);

        // Staged enforcement: a non-empty allowlist limits the gate to those modules and
        // fails closed on unannotated handlers inside them; an empty allowlist keeps the
        // gate to annotated handlers only (the RB-2.5 inventory / RB-2.6 guard completeness).
        List<String> modules = rbacProperties.enforceModules();
        boolean allowlistActive = !modules.isEmpty();
        boolean moduleInScope = !allowlistActive || matchesModule(handlerMethod, modules);

        if (requires == null) {
            if (allowlistActive && moduleInScope) {
                if (mode == RbacProperties.Enforcement.ENFORCE) {
                    deny(response, "ACCESS_DENIED");
                    return false;
                }
                // SHADOW: make would-be denials for missing annotations visible during soak.
                log.info("RBAC_SHADOW decision=DENY reason=ungated_module role={} path={} requestId={}",
                        currentRole(), path, requestId(request));
            }
            return true;
        }

        Action action = requires.action().resolvedFor(request.getMethod());
        String role = currentRole();
        boolean allowed = action != null && role != null
                && permissionService.hasPermission(role, requires.menu(), action);

        if (mode == RbacProperties.Enforcement.SHADOW) {
            log.info("RBAC_SHADOW decision={} role={} menu={} action={} path={} requestId={}",
                    allowed ? "ALLOW" : "DENY", role, requires.menu(), action, path, requestId(request));
            shadowRecorder.record(role, requires.menu(), action, allowed, request.getMethod(), pattern(request, path));
            return true;
        }

        if (allowlistActive && !moduleInScope) {
            return true;
        }
        if (!allowed) {
            deny(response, requires.denialCode());
            return false;
        }
        return true;
    }

    /** True when the handler's module is staged for enforcement (or no allowlist is set). */
    private static boolean matchesModule(HandlerMethod handlerMethod, List<String> modules) {
        String segment = moduleSegment(handlerMethod.getBeanType().getPackageName());
        String simpleName = handlerMethod.getBeanType().getSimpleName();
        for (String module : modules) {
            if (module.equalsIgnoreCase(segment) || module.equalsIgnoreCase(simpleName)) {
                return true;
            }
        }
        return false;
    }

    /** First package segment after {@code com.ikonex.ibs_api}, e.g. {@code systemsetup}. */
    private static String moduleSegment(String packageName) {
        String prefix = "com.ikonex.ibs_api.";
        if (packageName == null || packageName.isBlank()) {
            return "";
        }
        if (packageName.startsWith(prefix)) {
            String rest = packageName.substring(prefix.length());
            int dot = rest.indexOf('.');
            return dot < 0 ? rest : rest.substring(0, dot);
        }
        return packageName;
    }

    /** The endpoint's pattern ({@code /customers/{id}}), so one endpoint is one line whatever the id. */
    private static String pattern(HttpServletRequest request, String path) {
        Object best = request.getAttribute(org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return best != null ? best.toString() : path;
    }

    private boolean isInfrastructure(String path) {
        return path.startsWith("/actuator")
                || path.startsWith("/swagger-ui")
                || path.startsWith("/v3/api-docs");
    }

    private static String currentRole() {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        return user == null ? null : user.getRole();
    }

    private static String requestId(HttpServletRequest request) {
        String header = request.getHeader("X-Request-Id");
        return header == null ? "-" : header;
    }

    private static <A extends java.lang.annotation.Annotation> A findAnnotation(
            HandlerMethod handlerMethod, Class<A> type) {
        A onMethod = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), type);
        if (onMethod != null) {
            return onMethod;
        }
        return AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), type);
    }

    private void deny(HttpServletResponse response, String denialCode) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", HttpServletResponse.SC_FORBIDDEN);
        body.put("success", false);
        body.put("code", denialCode);
        body.put("message", "Access denied");
        body.put("timestamp", Instant.now().toString());
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), body);
    }
}
