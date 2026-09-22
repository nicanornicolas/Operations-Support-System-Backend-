package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.common.idempotency.IdempotencyInterceptor;
import com.ikonex.ibs_api.security.stepup.StepUpRequestInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers the {@code @RequireStepUp} enforcement interceptor (MVC-level, post-filter-chain). */
@Configuration
@RequiredArgsConstructor
public class StepUpWebMvcConfigurer implements WebMvcConfigurer {

    private final StepUpRequestInterceptor stepUpRequestInterceptor;
    private final IdempotencyInterceptor idempotencyInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(idempotencyInterceptor).addPathPatterns("/api/v1/tv/payments/initiate");
        registry.addInterceptor(stepUpRequestInterceptor);
    }
}
