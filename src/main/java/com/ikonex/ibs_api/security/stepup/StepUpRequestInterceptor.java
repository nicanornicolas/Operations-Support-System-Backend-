package com.ikonex.ibs_api.security.stepup;

import com.ikonex.ibs_api.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Runs after the Spring Security filter chain: when the resolved handler method
 * carries {@link RequireStepUp}, verifies the {@code X-Step-Up-Token} against
 * the current principal and raises HTTP 428 when absent/invalid/expired.
 */
@Component
@RequiredArgsConstructor
public class StepUpRequestInterceptor implements HandlerInterceptor {

    private final StepUpTokenVerifier stepUpTokenVerifier;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        if (handlerMethod.hasMethodAnnotation(RequireStepUp.class)) {
            stepUpTokenVerifier.verify(
                    request.getHeader("X-Step-Up-Token"),
                    SecurityUtils.getCurrentUsername());
        }
        return true;
    }
}